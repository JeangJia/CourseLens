from pydantic import BaseModel, Field


class ProbeRequest(BaseModel):
    path: str = Field(..., description="视频文件绝对路径")


class ProbeResponse(BaseModel):
    duration_ms: int
    format: str | None = None
    has_audio: bool
    video_codec: str | None = None
    width: int | None = None
    height: int | None = None
    size_bytes: int | None = None


class ExtractAudioRequest(BaseModel):
    video_path: str
    out_dir: str
    segment: bool = Field(default=False, description="是否按静音点切分")


class Segment(BaseModel):
    start_ms: int
    end_ms: int


class ExtractAudioResponse(BaseModel):
    audio_path: str
    duration_ms: int
    segments: list[Segment] = []


class RenderPptxRequest(BaseModel):
    outline_json: str = Field(..., description="PPT 大纲 JSON 字符串")
    out_dir: str
    template: str | None = None


class RenderPptxResponse(BaseModel):
    pptx_path: str
    page_count: int
    template: str
    overflow_rate: float
    overflow_slides: list[int] = []


class TranscribeRequest(BaseModel):
    audio_path: str
    language: str | None = None
    prompt: str | None = Field(default=None, description="术语偏置提示词")


class TranscriptSegment(BaseModel):
    start_ms: int
    end_ms: int
    text: str


class TranscribeResponse(BaseModel):
    language: str
    duration_ms: int
    model: str
    segments: list[TranscriptSegment] = []
