"""薄 AI 服务的全部配置，均可用环境变量覆盖。"""

import os
from dataclasses import dataclass, field


def _env_int(name: str, default: int) -> int:
    raw = os.getenv(name)
    return int(raw) if raw else default


@dataclass(frozen=True)
class Settings:
    # 默认只监听本机，Java 主服务通过 127.0.0.1 调用
    host: str = os.getenv("AI_HOST", "127.0.0.1")
    port: int = _env_int("AI_PORT", 8000)

    # 音频产物根目录，需与 Java 侧 courselens.ai.work-dir 保持一致
    work_dir: str = os.getenv("AI_WORK_DIR", "../CourseLend-backend/data/ai")

    ffmpeg_bin: str = os.getenv("FFMPEG_BIN", "ffmpeg")
    ffprobe_bin: str = os.getenv("FFPROBE_BIN", "ffprobe")

    # 单次处理的超时（秒），60 分钟视频抽音轨也够用
    media_timeout_sec: int = _env_int("AI_MEDIA_TIMEOUT_SEC", 900)

    # 静音切分阈值
    silence_noise_db: str = os.getenv("AI_SILENCE_NOISE_DB", "-35dB")
    silence_min_sec: float = float(os.getenv("AI_SILENCE_MIN_SEC", "0.6"))

    # ---------- 本地语音识别（faster-whisper） ----------
    # tiny / base / small / medium，越大越准也越慢；small 在中文课程上比较均衡
    asr_model: str = os.getenv("AI_ASR_MODEL", "small")
    asr_device: str = os.getenv("AI_ASR_DEVICE", "cpu")
    asr_compute_type: str = os.getenv("AI_ASR_COMPUTE", "int8")
    asr_language: str = os.getenv("AI_ASR_LANGUAGE", "zh")
    # 术语偏置：显著降低同音字错误（导数 → 岛树）
    asr_prompt: str = os.getenv(
        "AI_ASR_PROMPT",
        "这是一节大学课程，涉及函数、导数、定理、公式、定义、例题、变量、参数、结论。",
    )
    asr_vad: bool = os.getenv("AI_ASR_VAD", "false").lower() == "true"
    # 置 true 则只用本地缓存权重，不联网检查更新（离线环境推荐）
    asr_offline: bool = os.getenv("AI_ASR_OFFLINE", "false").lower() == "true"


settings = Settings()
