"""CourseLens 薄 AI 服务。

职责边界（写死在代码里）：
  - 只做媒体处理：探测元信息、抽音轨、按静音切分
  - 无状态：不连数据库、不存任务状态、不写业务逻辑
  - 由 Java 主服务内网调用，默认只监听 127.0.0.1
"""

from fastapi import FastAPI, HTTPException

from .asr import whisper_asr
from .asr.whisper_asr import AsrError, AsrUnavailable
from .config import settings
from .media import audio
from .media.audio import MediaError, MediaUnavailable
from .ppt import renderer
from .ppt.renderer import PptError
from .schemas import (
    ExtractAudioRequest,
    ExtractAudioResponse,
    ProbeRequest,
    ProbeResponse,
    RenderPptxRequest,
    RenderPptxResponse,
    TranscribeRequest,
    TranscribeResponse,
)

app = FastAPI(title="CourseLens AI", version="0.1.0", docs_url="/docs")


@app.get("/health")
def health() -> dict:
    return {
        "status": "UP",
        "ffmpeg": audio.ffmpeg_available(),
        "ffprobe": audio.ffprobe_available(),
        "ffmpegPath": audio.ffmpeg_path(),
        "asr": whisper_asr.available(),
        "asrModel": settings.asr_model,
        "workDir": settings.work_dir,
    }


@app.post("/internal/probe", response_model=ProbeResponse)
def probe(request: ProbeRequest) -> ProbeResponse:
    try:
        return audio.probe(request.path)
    except MediaUnavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except MediaError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/internal/extract-audio", response_model=ExtractAudioResponse)
def extract_audio(request: ExtractAudioRequest) -> ExtractAudioResponse:
    try:
        return audio.extract_audio(request.video_path, request.out_dir, request.segment)
    except MediaUnavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except MediaError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc


@app.post("/internal/render-pptx", response_model=RenderPptxResponse)
def render_pptx(request: RenderPptxRequest) -> RenderPptxResponse:
    import json

    try:
        outline = json.loads(request.outline_json)
    except json.JSONDecodeError as exc:
        raise HTTPException(status_code=400, detail=f"大纲不是合法 JSON: {exc}") from exc

    try:
        result = renderer.render(outline, request.out_dir, request.template)
    except PptError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    return RenderPptxResponse(**result)


@app.post("/internal/transcribe", response_model=TranscribeResponse)
def transcribe(request: TranscribeRequest) -> TranscribeResponse:
    try:
        result = whisper_asr.transcribe(
            request.audio_path, request.language, request.prompt
        )
    except AsrUnavailable as exc:
        raise HTTPException(status_code=503, detail=str(exc)) from exc
    except AsrError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    return TranscribeResponse(**result)


if __name__ == "__main__":
    import uvicorn

    uvicorn.run("app.main:app", host=settings.host, port=settings.port, reload=False)
