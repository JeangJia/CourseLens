FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    AI_HOST=0.0.0.0 \
    AI_PORT=8000 \
    AI_WORK_DIR=/app/data/ai \
    HF_HOME=/app/data/hf

# 容器内装系统 ffmpeg（含 ffprobe），服务会自动优先使用它
RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements.txt .
RUN pip install -r requirements.txt

COPY app ./app

EXPOSE 8000
CMD ["python", "-m", "uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
