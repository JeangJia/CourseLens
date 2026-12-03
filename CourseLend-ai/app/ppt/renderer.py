"""PPT 渲染：把结构化大纲渲染成可编辑的 .pptx。

纯本地模板渲染，不调用任何模型；文字与形状在 PowerPoint 里可继续编辑。
版式约束：按文本长度估算行数，自动缩字号；超出容量则报溢出。
"""

import math
from pathlib import Path

from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.util import Inches, Pt

SLIDE_W = 13.333
SLIDE_H = 7.5

TEMPLATES: dict[str, dict] = {
    "campus-blue": {
        "bg": RGBColor(0x0F, 0x1B, 0x2D),
        "title": RGBColor(0xFF, 0xFF, 0xFF),
        "accent": RGBColor(0x4C, 0x8D, 0xFF),
        "body": RGBColor(0xD7, 0xE2, 0xF2),
        "font": "Microsoft YaHei",
    },
    "minimal-light": {
        "bg": RGBColor(0xFF, 0xFF, 0xFF),
        "title": RGBColor(0x1B, 0x24, 0x32),
        "accent": RGBColor(0x2F, 0x6F, 0xD0),
        "body": RGBColor(0x3A, 0x46, 0x58),
        "font": "Microsoft YaHei",
    },
    "dark-contrast": {
        "bg": RGBColor(0x11, 0x11, 0x11),
        "title": RGBColor(0xFF, 0xFF, 0xFF),
        "accent": RGBColor(0xF2, 0xB2, 0x33),
        "body": RGBColor(0xE6, 0xE6, 0xE6),
        "font": "Microsoft YaHei",
    },
    "warm-paper": {
        "bg": RGBColor(0xFA, 0xF6, 0xEF),
        "title": RGBColor(0x3A, 0x2E, 0x22),
        "accent": RGBColor(0xB5, 0x65, 0x1D),
        "body": RGBColor(0x4A, 0x3F, 0x33),
        "font": "Microsoft YaHei",
    },
}

MAX_POINTS_PER_SLIDE = 6


class PptError(RuntimeError):
    """大纲不合法或渲染失败。"""


def render(outline: dict, out_dir: str, template: str | None = None) -> dict:
    if not isinstance(outline, dict):
        raise PptError("大纲必须是 JSON 对象")

    slides_spec = outline.get("slides")
    if not isinstance(slides_spec, list) or not slides_spec:
        raise PptError("大纲里没有 slides")

    theme_name = template or outline.get("template") or "campus-blue"
    theme = TEMPLATES.get(theme_name, TEMPLATES["campus-blue"])

    prs = Presentation()
    prs.slide_width = Inches(SLIDE_W)
    prs.slide_height = Inches(SLIDE_H)

    overflow_slides: list[int] = []
    title = str(outline.get("title") or "课程课件")

    for spec in slides_spec:
        if not isinstance(spec, dict):
            continue
        kind = str(spec.get("type") or "CONTENT").upper()
        slide_title = str(spec.get("title") or "")
        points = [str(p) for p in (spec.get("points") or []) if str(p).strip()]

        if kind == "COVER":
            _cover(prs, theme, slide_title or title)
        elif kind == "TOC":
            _toc(prs, theme, slide_title or "目录", points)
        elif kind == "SUMMARY":
            _bullets(prs, theme, slide_title or "小结", points, overflow_slides)
        else:
            _bullets(prs, theme, slide_title or "内容", points, overflow_slides)

    out = Path(out_dir).expanduser()
    out.mkdir(parents=True, exist_ok=True)
    pptx_path = out / "slides.pptx"
    prs.save(str(pptx_path))

    total = len(prs.slides)
    return {
        "pptx_path": str(pptx_path.resolve()),
        "page_count": total,
        "template": theme_name,
        "overflow_rate": round(len(overflow_slides) / max(1, total), 3),
        "overflow_slides": overflow_slides,
    }


# ---------------------------------------------------------------- 版式

def _new_slide(prs, theme: dict):
    slide = prs.slides.add_slide(prs.slide_layouts[6])
    fill = slide.background.fill
    fill.solid()
    fill.fore_color.rgb = theme["bg"]
    return slide


def _textbox(slide, left, top, width, height, text, size, color, bold=False,
             align=PP_ALIGN.LEFT, font=None):
    box = slide.shapes.add_textbox(Inches(left), Inches(top), Inches(width), Inches(height))
    frame = box.text_frame
    frame.word_wrap = True
    frame.vertical_anchor = MSO_ANCHOR.TOP

    paragraph = frame.paragraphs[0]
    paragraph.alignment = align
    run = paragraph.add_run()
    run.text = text
    run.font.size = Pt(size)
    run.font.bold = bold
    run.font.color.rgb = color
    if font:
        run.font.name = font
    return box


def _accent_bar(slide, theme: dict, left=0.9, top=1.55, width=1.6, height=0.08):
    shape = slide.shapes.add_shape(1, Inches(left), Inches(top), Inches(width), Inches(height))
    shape.fill.solid()
    shape.fill.fore_color.rgb = theme["accent"]
    shape.line.fill.background()
    return shape


def _cover(prs, theme: dict, title: str):
    slide = _new_slide(prs, theme)
    _accent_bar(slide, theme, left=0.9, top=2.6, width=2.2, height=0.1)
    _textbox(slide, 0.9, 2.85, 11.5, 1.6, title, 40, theme["title"], bold=True,
             font=theme["font"])
    _textbox(slide, 0.9, 4.45, 11.5, 0.6, "课镜 CourseLens 自动生成", 14,
             theme["accent"], font=theme["font"])


def _toc(prs, theme: dict, title: str, points: list[str]):
    slide = _new_slide(prs, theme)
    _accent_bar(slide, theme)
    _textbox(slide, 0.9, 0.7, 11.5, 0.9, title, 30, theme["title"], bold=True,
             font=theme["font"])

    if not points:
        points = ["（无目录）"]

    size = _fit_size(points, 10.5, 4.4, start=22, minimum=14)
    box = slide.shapes.add_textbox(Inches(1.2), Inches(2.0), Inches(10.5), Inches(4.4))
    frame = box.text_frame
    frame.word_wrap = True

    for index, point in enumerate(points):
        paragraph = frame.paragraphs[0] if index == 0 else frame.add_paragraph()
        paragraph.space_after = Pt(10)
        run = paragraph.add_run()
        run.text = f"{index + 1:02d}  {point}"
        run.font.size = Pt(size)
        run.font.color.rgb = theme["body"]
        run.font.name = theme["font"]


def _bullets(prs, theme: dict, title: str, points: list[str], overflow: list[int]):
    if not points:
        points = ["（本页无要点）"]

    chunks = [points[i:i + MAX_POINTS_PER_SLIDE]
              for i in range(0, len(points), MAX_POINTS_PER_SLIDE)]

    for chunk_index, chunk in enumerate(chunks):
        slide = _new_slide(prs, theme)
        page_no = len(prs.slides)

        heading = title if chunk_index == 0 else f"{title}（续）"
        _textbox(slide, 0.9, 0.6, 11.5, 0.8, heading, 28, theme["title"], bold=True,
                 font=theme["font"])
        _accent_bar(slide, theme, top=1.45)

        body_w, body_h = 11.2, 4.9
        size = _fit_size(chunk, body_w, body_h, start=22, minimum=12)
        if _lines_needed(chunk, body_w, size) * size * 1.5 / 72 > body_h:
            overflow.append(page_no)

        box = slide.shapes.add_textbox(Inches(1.1), Inches(1.85), Inches(body_w), Inches(body_h))
        frame = box.text_frame
        frame.word_wrap = True

        for index, point in enumerate(chunk):
            paragraph = frame.paragraphs[0] if index == 0 else frame.add_paragraph()
            paragraph.space_after = Pt(12)
            run = paragraph.add_run()
            run.text = f"· {point}"
            run.font.size = Pt(size)
            run.font.color.rgb = theme["body"]
            run.font.name = theme["font"]


# ---------------------------------------------------------------- 估算

def _chars_per_line(width_in: float, size_pt: int) -> int:
    """中文字宽约等于字号，粗略换算每行能放多少字。"""
    return max(6, int(width_in * 72 / max(1, size_pt)))


def _lines_needed(points: list[str], width_in: float, size_pt: int) -> int:
    per_line = _chars_per_line(width_in, size_pt)
    return sum(max(1, math.ceil(len(p) / per_line)) for p in points)


def _fit_size(points: list[str], width_in: float, height_in: float,
              start: int = 22, minimum: int = 12) -> int:
    for size in range(start, minimum - 1, -1):
        needed = _lines_needed(points, width_in, size) * size * 1.5 / 72
        if needed <= height_in:
            return size
    return minimum
