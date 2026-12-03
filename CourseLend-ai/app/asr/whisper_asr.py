"""本地语音识别（faster-whisper）。

完全离线：模型权重首次加载后缓存在本地，之后不再联网；不调用任何付费 API。

两个关键工程点：
  1. 不走 PyAV 解码——直接用 wave + numpy 读 16k 单声道 wav，避开版本兼容问题；
  2. 支持 initial_prompt 术语偏置——中文同音字（导数/岛树）靠提示词纠正。
"""

import tempfile
import wave
from pathlib import Path

from ..config import settings
from ..media import audio as media_audio


class AsrError(RuntimeError):
    """可直接翻译成 HTTP 4xx 的识别错误。"""


class AsrUnavailable(AsrError):
    """模型或依赖缺失，对应 HTTP 503。"""


_model = None
_model_key = None


def available() -> bool:
    try:
        import faster_whisper  # noqa: F401

        return True
    except Exception:
        return False


def _load_model(model_name: str, device: str, compute_type: str):
    global _model, _model_key
    key = (model_name, device, compute_type)
    if _model is not None and _model_key == key:
        return _model

    try:
        from faster_whisper import WhisperModel
    except Exception as exc:  # pragma: no cover
        raise AsrUnavailable(f"faster-whisper 未安装: {exc}") from exc

    try:
        if settings.asr_offline:
            _model = WhisperModel(model_name, device=device, compute_type=compute_type,
                                  local_files_only=True)
        else:
            try:
                _model = WhisperModel(model_name, device=device, compute_type=compute_type)
            except Exception:
                # 网络不通时退回本地缓存
                _model = WhisperModel(model_name, device=device, compute_type=compute_type,
                                      local_files_only=True)
    except Exception as exc:
        raise AsrUnavailable(
            f"加载模型 {model_name} 失败（首次使用需联网下载权重）: {exc}"
        ) from exc
    _model_key = key
    return _model


def _read_wav(path: Path):
    import numpy as np

    with wave.open(str(path), "rb") as handle:
        channels = handle.getnchannels()
        rate = handle.getframerate()
        frames = handle.readframes(handle.getnframes())

    if rate != 16000 or channels != 1:
        raise AsrError(f"音频必须是 16k 单声道 wav，当前 {rate}Hz/{channels}ch")

    return np.frombuffer(frames, dtype=np.int16).astype("float32") / 32768.0


def _ensure_wav(path: Path) -> Path:
    """非 16k 单声道 wav 时，用 ffmpeg 转一份临时文件。"""
    if path.suffix.lower() == ".wav":
        try:
            with wave.open(str(path), "rb") as handle:
                if handle.getframerate() == 16000 and handle.getnchannels() == 1:
                    return path
        except wave.Error as exc:
            raise AsrError(f"无法读取音频文件: {exc}") from exc

    ffmpeg = media_audio.ffmpeg_path()
    if not ffmpeg:
        raise AsrUnavailable("ffmpeg 不可用，无法转换音频")

    tmp = Path(tempfile.gettempdir()) / f"courselens-asr-{path.stem}.wav"
    result = media_audio._run(
        [ffmpeg, "-y", "-hide_banner", "-loglevel", "error",
         "-i", str(path), "-vn", "-ac", "1", "-ar", "16000",
         "-c:a", "pcm_s16le", str(tmp)],
        timeout=settings.media_timeout_sec,
    )
    if result.returncode != 0:
        raise AsrError(f"ffmpeg 转码失败: {result.stderr.strip()[:200]}")
    return tmp


def transcribe(
    audio_path: str,
    language: str | None = None,
    prompt: str | None = None,
) -> dict:
    if not available():
        raise AsrUnavailable("faster-whisper 未安装")

    source = Path(audio_path).expanduser()
    if not source.is_file():
        raise AsrError(f"音频文件不存在: {audio_path}")

    wav_path = _ensure_wav(source)
    samples = _read_wav(wav_path)

    model = _load_model(settings.asr_model, settings.asr_device, settings.asr_compute_type)

    # 基础术语提示 + 调用方补充的上下文（如视频标题），一起做偏置
    hints = [h.strip() for h in (settings.asr_prompt, prompt) if h and h.strip()]
    initial_prompt = "\n".join(hints) or None

    try:
        segments, info = model.transcribe(
            samples,
            language=language or settings.asr_language,
            initial_prompt=initial_prompt,
            vad_filter=settings.asr_vad,
            beam_size=5,
        )
        payload = []
        for segment in segments:
            text = segment.text.strip()
            if not text:
                continue
            payload.append({
                "start_ms": int(segment.start * 1000),
                "end_ms": int(segment.end * 1000),
                "text": text,
            })
    except AsrUnavailable:
        raise
    except Exception as exc:
        raise AsrError(f"识别失败: {exc}") from exc

    return {
        "language": getattr(info, "language", None) or (language or settings.asr_language),
        "duration_ms": int(len(samples) / 16000 * 1000),
        "model": settings.asr_model,
        "segments": payload,
    }
