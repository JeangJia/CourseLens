# CourseLens 课镜

把课程视频转成可复习的学习资料：自动转写 → 抽取知识点 → 生成总结、重点卡与 PPT。
整套链路全部跑在本地，模型走 Ollama + faster-whisper，不依赖付费 API。

## 项目结构

```
.
├── CourseLend-backend    Spring Boot 3 主服务（业务、鉴权、任务编排）
├── CourseLend-ai         FastAPI 薄 AI 服务（媒体探测、抽音轨、切分、转写、渲染 PPT）
├── CourseLend-frontend   Vue 3 + Vite 前端
├── eval/                 规则基线 vs 大模型的对照实验脚本与报告
├── 设计/                 课程设计相关文档
├── docker-compose.yml    一键启动 MySQL + AI + 后端 + 前端
└── .env.example          环境变量样例
```

技术栈：Java 21 / Spring Boot 3.5 / MyBatis-Plus / MySQL 8.4 / JWT；Python 3.12 / FastAPI / faster-whisper / ffmpeg / python-pptx；Vue 3 / TypeScript / Vite 8 / Element Plus / Pinia。

## 环境准备

| 依赖 | 版本 | 用途 |
| --- | --- | --- |
| JDK | 21 | 后端编译运行 |
| Maven | 3.9+ | 后端构建（仓库未带 `mvnw`） |
| Node.js | `^22.18.0` 或 `>=24.12.0` | 前端构建 |
| Python | 3.11+（推荐 3.12） | AI 服务 |
| MySQL | 8.x | 数据库；也可用 Docker 起 |
| ffmpeg / ffprobe | 任意较新版本 | 抽音轨、探测时长（`ffprobe` 必须存在） |
| Ollama | 最新版 | 本地大模型推理 |
| Docker Desktop | 可选 | 一键启动方式 |

```bash
# macOS 安装示例
brew install openjdk@21 maven node ffmpeg
brew install --cask docker        # 或者直接装 Docker Desktop
brew install ollama && brew services start ollama
ollama pull qwen2.5:7b            # 默认模型，约 4.7GB
```

首次转写时 faster-whisper 会自动下载 `small` 权重（几百 MB），需要联网；离线机器请提前把权重放进缓存目录并设置 `AI_ASR_OFFLINE=true`。

## 启动方式一：Docker Compose（推荐）

```bash
cp .env.example .env              # 按需修改密码、模型
docker compose up -d --build
docker compose ps                 # 等 mysql / ai 变为 healthy
```

前端 <http://localhost:5173>，后端 <http://localhost:8080>，AI 服务 <http://localhost:8000/docs>，MySQL 暴露在宿主机 `3307`。

容器里的后端通过 `host.docker.internal` 访问宿主机 Ollama，因此 Ollama 必须监听所有网卡（macOS）：

```bash
launchctl setenv OLLAMA_HOST 0.0.0.0
# 然后退出并重新打开 Ollama，或重启服务
```

不打算用大模型时，在 `docker-compose.yml` 的 `backend.environment` 里加一行 `LLM_ENABLED: "false"`，系统会走规则版基线，功能仍可用；本地开发时直接 `export LLM_ENABLED=false` 再启动后端。

停止 / 清空数据：

```bash
docker compose down               # 停止容器，保留数据卷
docker compose down -v            # 连 MySQL 数据一起删除
```

## 启动方式二：本地开发（热更新）

建议按 MySQL → AI 服务 → 后端 → 前端的顺序启动。

### 1. MySQL

本机已装 MySQL 时，后端默认连 `localhost:3306`，账号密码写在 `CourseLend-backend/application-local.yml`（该文件不提交）：

```yaml
spring:
  datasource:
    username: root
    password: 你的密码
```

没有本机 MySQL 时，用 Docker 只起数据库（映射到宿主机 `3307`），此时把 `application-local.yml` 改成：

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3307/courselens?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true
    username: courselens
    password: courselens
```

```bash
docker compose up -d mysql
```

建库无需手动执行：默认 JDBC 串带 `createDatabaseIfNotExist=true`，首次启动会用 `src/main/resources/db/courselens.sql` 自动建表并写入演示数据。

### 2. AI 服务（8000）

```bash
cd CourseLend-ai
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
python -m uvicorn app.main:app --host 127.0.0.1 --port 8000
```

产物默认写到 `../CourseLend-backend/data/ai`，与后端默认的 `courselens.ai.work-dir` 对齐，无需额外配置。可用 `AI_ASR_MODEL=tiny|base|small|medium` 调整识别精度与速度。

### 3. 后端（8080）

```bash
cd CourseLend-backend
mvn spring-boot:run
```

打包运行：

```bash
mvn -DskipTests package
java -jar target/CourseLend-backend-0.0.1-SNAPSHOT.jar
```

### 4. 前端（5173）

```bash
cd CourseLend-frontend
npm ci
npm run dev
```

开发服务器已把 `/api` 和 `/files` 代理到 `http://localhost:8080`，直接访问 <http://localhost:5173>。

### 5. Ollama

```bash
ollama serve
ollama pull qwen2.5:7b
```

本地直连无需改配置；换成商用 API 时设置 `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` 即可（OpenAI 兼容协议）。

## 演示账号

| 用户名 | 密码 | 角色 |
| --- | --- | --- |
| `admin` | `admin123` | 管理员 |
| `student` | `admin123` | 学生 |

## 关键配置

后端环境变量（括号内为默认值）：

| 变量 | 说明 |
| --- | --- |
| `DB_URL` | JDBC 连接串（`jdbc:mysql://localhost:3306/courselens...`） |
| `DB_USERNAME` / `DB_PASSWORD` | 数据库账号 |
| `AI_BASE_URL` | AI 服务地址（`http://127.0.0.1:8000`） |
| `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` | 模型接口（`http://127.0.0.1:11434/v1` / `qwen2.5:7b` / `ollama`） |
| `LLM_ENABLED` | 关闭后只走规则基线（`true`） |
| `UPLOAD_DIR` / `AI_WORK_DIR` | 上传与中间产物目录（`./data/uploads` / `./data/ai`） |
| `AUTH_SECRET` | JWT 密钥，上线前务必替换 |

AI 服务：`AI_HOST`、`AI_PORT`、`AI_WORK_DIR`、`AI_ASR_MODEL`、`AI_ASR_DEVICE`、`AI_ASR_COMPUTE`、`AI_ASR_LANGUAGE`、`AI_ASR_OFFLINE`、`FFMPEG_BIN`、`FFPROBE_BIN`。

## 验证启动是否成功

```bash
curl http://localhost:8080/api/system/health   # 后端 + AI + 数据库状态
curl http://localhost:8000/health              # AI 服务、ffmpeg、ASR 可用性
```

`/api/system/health` 中 `aiService` 为 `UP`、`aiAsr` 为 `true` 即整条链路就绪。

## 评测（可选）

需先启动后端并保证 `admin/admin123` 可用：

```bash
python3 eval/run_eval.py --limit 2
python3 eval/run_eval.py --strategies rule,llm --base http://localhost:8080/api
```

报告输出到 `eval/reports/<时间戳>/`，其中 `manual_sheet.csv` 用于人工评分。

## 常见问题

- **抽音轨报 503**：缺少 `ffprobe`，执行 `brew install ffmpeg`。`imageio-ffmpeg` 只能兜底 `ffmpeg`，不含 `ffprobe`。
- **容器里模型调用失败**：Ollama 未监听 `0.0.0.0`，按上文 `launchctl setenv OLLAMA_HOST 0.0.0.0` 后重启 Ollama。
- **端口冲突**：前端 5173、后端 8080、AI 8000、MySQL 宿主 3307，被占用时改 `docker-compose.yml` 或启动参数。
- **首次转写很慢**：正在下载 whisper 权重并做 CPU 推理，属正常现象；可先用 `AI_ASR_MODEL=tiny` 调试。
- **登录后接口 401**：令牌默认有效期 168 小时，换 `AUTH_SECRET` 会导致旧令牌失效，重新登录即可。
