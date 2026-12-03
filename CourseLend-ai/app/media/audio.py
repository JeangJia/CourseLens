"""只做 Java 做不了的事：读元信息、抽音轨、按静音点切分。

这里不写任何业务判断，也不知道任务、知识点是什么。

二进制解析策略（按优先级降级）：
  1. 系统 PATH 里的 ffmpeg + ffprobe（生产推荐）
  2. PATH 里有 ffmpeg 但没有 ffprobe → 解析 `ffmpeg -i` 的 stderr
  3. 都没有 → 用 imageio-ffmpeg 自带的 ffmpeg，同样走 stderr 解析
"""

import json
import re
import shutil
import subprocess
from pathlib import Path

from ..config import settings
from ..schemas import ExtractAudioResponse, ProbeResponse, Segment


class MediaError(RuntimeError):
    """可直接翻译成 HTTP 4xx 的媒体处理错误。"""


class MediaUnavailable(MediaError):
    """ffmpeg / ffprobe 缺失，对应 HTTP 503。"""


# ---------------------------------------------------------------- 二进制解析

def _bundled_ffmpeg() -> str | None:
    try:
        import imageio_ffmpeg  # 可选依赖

        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return None


def ffmpeg_path() -> str | None:
    return shutil.which(settings.ffmpeg_bin) or _bundled_ffmpeg()


def ffprobe_path() -> str | None:
    return shutil.which(settings.ffprobe_bin)


def ffmpeg_available() -> bool:
    return ffmpeg_path() is not None


def ffprobe_available() -> bool:
    return ffprobe_path() is not None


def _require_ffmpeg() -> str:
    path = ffmpeg_path()
    if not path:
        raise MediaUnavailable("ffmpeg 未安装：请 brew install ffmpeg 或 pip install imageio-ffmpeg")
    return path


def _run(cmd: list[str], timeout: int) -> subprocess.CompletedProcess:
    try:
        return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, check=False)
    except subprocess.TimeoutExpired as exc:
        raise MediaError(f"媒体处理超时（>{timeout}s）") from exc


def _require_file(path: str) -> Path:
    p = Path(path).expanduser()
    if not p.is_file():
        raise MediaError(f"文件不存在: {path}")
    return p


# ---------------------------------------------------------------- 元信息探测

_DURATION = re.compile(r"Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)")
_INPUT_FORMAT = re.compile(r"Input #0,\s*([^,]+),")


def probe(path: str) -> ProbeResponse:
    src = _require_file(path)

    ffprobe = ffprobe_path()
    if ffprobe:
        return _probe_with_ffprobe(ffprobe, src)

    return _probe_with_ffmpeg(_require_ffmpeg(), src)


def _probe_with_ffprobe(ffprobe: str, src: Path) -> ProbeResponse:
    result = _run(
        [
            ffprobe,
            "-v", "error",
            "-print_format", "json",
            "-show_format",
            "-show_streams",
            str(src),
        ],
        timeout=60,
    )
    if result.returncode != 0:
        raise MediaError(f"ffprobe 解析失败: {result.stderr.strip()[:300]}")

    data = json.loads(result.stdout or "{}")
    fmt = data.get("format") or {}
    streams = data.get("streams") or []
    audio = next((s for s in streams if s.get("codec_type") == "audio"), None)
    video = next((s for s in streams if s.get("codec_type") == "video"), None)
    size = fmt.get("size")

    return ProbeResponse(
        duration_ms=int(float(fmt.get("duration") or 0) * 1000),
        format=fmt.get("format_name"),
        has_audio=audio is not None,
        video_codec=(video or {}).get("codec_name"),
        width=int(video["width"]) if video and video.get("width") else None,
        height=int(video["height"]) if video and video.get("height") else None,
        size_bytes=int(size) if size else src.stat().st_size,
    )


def _probe_with_ffmpeg(ffmpeg: str, src: Path) -> ProbeResponse:
    """没有 ffprobe 时，从 `ffmpeg -i` 的 stderr 里抠元信息。

    ffmpeg 只给一个输入文件时会以退出码 1 结束，这是预期行为。
    """
    result = _run([ffmpeg, "-hide_banner", "-i", str(src)], timeout=60)
    stderr = result.stderr or ""

    duration_match = _DURATION.search(stderr)
    duration_ms = 0
    if duration_match:
        hours, minutes, seconds = duration_match.groups()
        duration_ms = int((int(hours) * 3600 + int(minutes) * 60 + float(seconds)) * 1000)

    has_audio = "Audio:" in stderr
    has_video = "Video:" in stderr

    if duration_ms == 0:
        raise MediaError(f"无法解析媒体信息: {stderr.strip()[:300]}")

    format_match = _INPUT_FORMAT.search(stderr)

    return ProbeResponse(
        duration_ms=duration_ms,
        format=format_match.group(1).strip() if format_match else src.suffix.lstrip("."),
        has_audio=has_audio,
        video_codec=None if not has_video else "unknown",
        width=None,
        height=None,
        size_bytes=src.stat().st_size,
    )


# ---------------------------------------------------------------- 抽音轨

def extract_audio(video_path: str, out_dir: str, segment: bool = False) -> ExtractAudioResponse:
    ffmpeg = _require_ffmpeg()
    src = _require_file(video_path)

    info = probe(video_path)
    if not info.has_audio:
        raise MediaError("该视频没有音轨，无法转写")

    out = Path(out_dir).expanduser()
    out.mkdir(parents=True, exist_ok=True)
    audio_path = out / "audio.wav"

    result = _run(
        [
            ffmpeg,
            "-y", "-hide_banner", "-loglevel", "error",
            "-i", str(src),
            "-vn",
            "-ac", "1",
            "-ar", "16000",
            "-c:a", "pcm_s16le",
            str(audio_path),
        ],
        timeout=settings.media_timeout_sec,
    )
    if result.returncode != 0:
        raise MediaError(f"ffmpeg 抽音轨失败: {result.stderr.strip()[:300]}")

    segments = detect_silence(ffmpeg, audio_path) if segment else []

    return ExtractAudioResponse(
        audio_path=str(audio_path.resolve()),
        duration_ms=info.duration_ms,
        segments=segments,
    )


# ---------------------------------------------------------------- 静音切分

_SILENCE_START = re.compile(r"silence_start:\s*([0-9.]+)")
_SILENCE_END = re.compile(r"silence_end:\s*([0-9.]+)")


def detect_silence(ffmpeg: str, audio_path: Path) -> list[Segment]:
    """用 silencedetect 找说话区间，作为长音频分段起点。

    只是启发式切分；语义边界仍由 Java 侧的知识点切分负责。
    """
    result = _run(
        [
            ffmpeg,
            "-hide_banner",
            "-nostats",
            "-i", str(audio_path),
            "-af", f"silencedetect=noise={settings.silence_noise_db}:d={settings.silence_min_sec}",
            "-f", "null",
            "-",
        ],
        timeout=settings.media_timeout_sec,
    )
    if result.returncode != 0:
        return []

    silences: list[tuple[float, float]] = []
    current_start: float | None = None
    for line in result.stderr.splitlines():
        start_match = _SILENCE_START.search(line)
        if start_match:
            current_start = float(start_match.group(1))
        end_match = _SILENCE_END.search(line)
        if end_match and current_start is not None:
            silences.append((current_start, float(end_match.group(1))))
            current_start = None

    duration = _duration_seconds(ffmpeg, audio_path)
    if duration <= 0:
        return []

    speech: list[Segment] = []
    cursor = 0.0
    for start, end in silences:
        if start > cursor:
            speech.append(Segment(start_ms=int(cursor * 1000), end_ms=int(start * 1000)))
        cursor = max(cursor, end)
    if cursor < duration:
        speech.append(Segment(start_ms=int(cursor * 1000), end_ms=int(duration * 1000)))

    return [s for s in speech if s.end_ms - s.start_ms >= 1000]


def _duration_seconds(ffmpeg: str, audio_path: Path) -> float:
    result = _run([ffmpeg, "-hide_banner", "-i", str(audio_path)], timeout=60)
    match = _DURATION.search(result.stderr or "")
    if not match:
        return 0.0
    hours, minutes, seconds = match.groups()
    return int(hours) * 3600 + int(minutes) * 60 + float(seconds)
