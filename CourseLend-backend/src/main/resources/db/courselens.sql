-- =====================================================================
-- 课镜 CourseLens 数据库结构 + 样例数据（唯一 SQL 源文件）
-- DBMS   : MySQL 8.0+ / 9.x
-- 字符集 : utf8mb4
-- 说明   : 本文件被 spring.sql.init.schema-locations 引用，每次启动都会执行；
--          所有语句均为幂等写法（CREATE TABLE IF NOT EXISTS / INSERT IGNORE），
--          也可直接手工导入：mysql -uroot -p courselens < courselens.sql
-- 注意   : 本文件不包含 CREATE DATABASE，请先自行创建库：
--          CREATE DATABASE courselens DEFAULT CHARACTER SET utf8mb4;
-- =====================================================================

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ---------------------------------------------------------------------
-- 1. 视频
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS video (
    id          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    title       VARCHAR(255) NOT NULL COMMENT '标题',
    source_type VARCHAR(16)  NOT NULL COMMENT 'UPLOAD 上传 / LINK 链接登记',
    source_url  VARCHAR(1024)         DEFAULT NULL COMMENT '来源地址，仅登记不解析',
    file_path   VARCHAR(512)          DEFAULT NULL COMMENT '相对上传目录的文件名',
    audio_path  VARCHAR(512)          DEFAULT NULL COMMENT '抽取出的音轨文件名',
    duration_ms INT                   DEFAULT NULL COMMENT '时长(毫秒)',
    format      VARCHAR(32)           DEFAULT NULL COMMENT '容器格式',
    has_audio   TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否含音轨',
    glossary    VARCHAR(500) DEFAULT NULL COMMENT '术语表，逗号分隔，用于 ASR 偏置',
    size_bytes  BIGINT                DEFAULT NULL COMMENT '文件大小',
    status      VARCHAR(16)  NOT NULL DEFAULT 'REGISTERED' COMMENT 'REGISTERED/READY/INVALID',
    created_by  BIGINT       NOT NULL DEFAULT 0 COMMENT '创建人',
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_video_created_by (created_by),
    KEY idx_video_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '视频';

-- ---------------------------------------------------------------------
-- 2. 授权登记（门禁：没有记录不允许建任务）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS copyright_record (
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    video_id      BIGINT       NOT NULL COMMENT '视频ID',
    license_type  VARCHAR(32)  NOT NULL COMMENT 'SELF_RECORDED/CC/PROVIDER_AUTHORIZED/LINK_ONLY',
    license_note  VARCHAR(1024)         DEFAULT NULL COMMENT '授权说明',
    evidence_path VARCHAR(512)          DEFAULT NULL COMMENT '授权凭证文件',
    confirmed_by  BIGINT       NOT NULL DEFAULT 0 COMMENT '登记人',
    confirmed_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_cr_video (video_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '视频授权登记';

-- ---------------------------------------------------------------------
-- 3. 任务
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS task (
    id           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    video_id     BIGINT      NOT NULL COMMENT '视频ID',
    outputs      VARCHAR(64) NOT NULL COMMENT 'SUMMARY,CARDS,PPT 逗号分隔',
    strategy     VARCHAR(16) NOT NULL DEFAULT 'auto' COMMENT 'auto/rule/llm，用于对照实验',
    status       VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/COMPLETED/PARTIAL/FAILED/CANCELED',
    current_step VARCHAR(32)          DEFAULT NULL COMMENT '当前步骤',
    cost_cents   INT         NOT NULL DEFAULT 0 COMMENT '累计费用(分)',
    started_at   DATETIME(3)          DEFAULT NULL,
    finished_at  DATETIME(3)          DEFAULT NULL,
    created_by   BIGINT      NOT NULL DEFAULT 0,
    created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_task_video (video_id),
    KEY idx_task_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '生成任务';

-- ---------------------------------------------------------------------
-- 4. 知识点时间轴（三类产出共享的父节点）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS knowledge_point (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    video_id   BIGINT       NOT NULL,
    parent_id  BIGINT                DEFAULT NULL,
    code       VARCHAR(32)  NOT NULL COMMENT '编号 1 / 1.2 / 1.2.3',
    level      TINYINT      NOT NULL COMMENT '1章节 2知识点 3子点',
    title      VARCHAR(255) NOT NULL,
    summary    TEXT                  DEFAULT NULL,
    start_ms   INT          NOT NULL,
    end_ms     INT          NOT NULL,
    order_no   INT          NOT NULL,
    confidence DECIMAL(4, 3)         DEFAULT NULL COMMENT '切分置信度',
    created_at DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_kp_video (video_id, order_no)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '知识点时间轴';

-- ---------------------------------------------------------------------
-- 5. 产出（总结 / 卡片集 / PPT，带版本）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS output (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    task_id       BIGINT      NOT NULL,
    video_id      BIGINT      NOT NULL,
    output_type   VARCHAR(16) NOT NULL COMMENT 'SUMMARY/CARDS/PPT',
    version       INT         NOT NULL DEFAULT 1,
    status        VARCHAR(16) NOT NULL DEFAULT 'OK' COMMENT 'OK/DEGRADED/FAILED',
    content       JSON                 DEFAULT NULL COMMENT '总结正文 / PPT大纲',
    file_path     VARCHAR(512)         DEFAULT NULL COMMENT 'pptx / docx 等文件',
    model_name    VARCHAR(64)          DEFAULT NULL,
    model_version VARCHAR(64)          DEFAULT NULL,
    ai_flag       TINYINT(1)  NOT NULL DEFAULT 1 COMMENT 'AI 生成标识',
    created_at    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_output (task_id, output_type, version),
    KEY idx_output_video (video_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '生成产出';

-- ---------------------------------------------------------------------
-- 6. 调用日志（成本台账 + 实验数据）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS api_call_log (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    task_id        BIGINT               DEFAULT NULL,
    provider       VARCHAR(32) NOT NULL,
    model          VARCHAR(64) NOT NULL,
    model_version  VARCHAR(64)          DEFAULT NULL,
    purpose        VARCHAR(32) NOT NULL COMMENT 'ASR/SEGMENT/SUMMARY/EXTRACT/OUTLINE/VISION',
    request_params JSON                 DEFAULT NULL,
    input_tokens   INT                  DEFAULT NULL,
    output_tokens  INT                  DEFAULT NULL,
    audio_ms       INT                  DEFAULT NULL,
    duration_ms    INT                  DEFAULT NULL,
    cost_cents     INT         NOT NULL DEFAULT 0,
    status         VARCHAR(16) NOT NULL DEFAULT 'OK',
    created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_log_task (task_id),
    KEY idx_log_purpose (purpose)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'API 调用日志';

-- ---------------------------------------------------------------------
-- 7. 句级逐字稿（"绑定原文句"的实体）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS transcript_sentence (
    id         BIGINT        NOT NULL AUTO_INCREMENT,
    video_id   BIGINT        NOT NULL,
    seq        INT           NOT NULL COMMENT '句序号',
    start_ms   INT           NOT NULL,
    end_ms     INT           NOT NULL,
    text       VARCHAR(1024) NOT NULL,
    confidence DECIMAL(4, 3)          DEFAULT NULL,
    PRIMARY KEY (id),
    KEY idx_ts_video (video_id, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '句级逐字稿';

-- ---------------------------------------------------------------------
-- 8. 产出条目（要点 / 卡片 / 名词 / 幻灯片）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS output_item (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    output_id          BIGINT       NOT NULL,
    knowledge_point_id BIGINT                DEFAULT NULL,
    sentence_id        BIGINT                DEFAULT NULL COMMENT '证据句ID，无证据则拦截',
    item_type          VARCHAR(16)  NOT NULL COMMENT 'POINT/CARD/TERM/ERROR_POINT/SLIDE',
    title              VARCHAR(255)          DEFAULT NULL,
    content            TEXT         NOT NULL,
    start_ms           INT                   DEFAULT NULL,
    end_ms             INT                   DEFAULT NULL,
    evidence_text      VARCHAR(1024)         DEFAULT NULL COMMENT '原文句',
    page_no            INT                   DEFAULT NULL,
    edited_by_user     TINYINT(1)   NOT NULL DEFAULT 0,
    created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_oi_output (output_id),
    KEY idx_oi_kp (knowledge_point_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '产出条目';

-- ---------------------------------------------------------------------
-- 9. 任务步骤（断点续跑 / 单独重试的锚点）
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS task_step (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    task_id     BIGINT       NOT NULL,
    step        VARCHAR(32)  NOT NULL COMMENT 'PROBE/EXTRACT_AUDIO/TRANSCRIBE/SEGMENT/SUMMARY/CARDS/PPT',
    status      VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/OK/DEGRADED/FAILED',
    attempt     INT          NOT NULL DEFAULT 0,
    output_ref  VARCHAR(512)          DEFAULT NULL,
    error_code  VARCHAR(32)           DEFAULT NULL,
    error_msg   VARCHAR(1024)         DEFAULT NULL,
    started_at  DATETIME(3)           DEFAULT NULL,
    finished_at DATETIME(3)           DEFAULT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_step (task_id, step)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '任务步骤';

-- ---------------------------------------------------------------------
-- 10. 用户
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS sys_user (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    username      VARCHAR(64)  NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(16)  NOT NULL DEFAULT 'STUDENT' COMMENT 'ADMIN/STUDENT',
    created_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_name (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '用户';

SET FOREIGN_KEY_CHECKS = 1;

-- =====================================================================
-- 样例数据（仅用于骨架联调，正式环境可整段删除）
-- =====================================================================

INSERT IGNORE INTO video
(id, title, source_type, source_url, file_path, duration_ms, format, has_audio, size_bytes, status, created_by)
VALUES
(1, '演示课程：Python 入门第一讲', 'UPLOAD', NULL, NULL, 600000, 'mp4', 1, 104857600, 'READY', 1),
(2, '演示课程：数据结构与算法导论', 'LINK', 'https://example.com/course/2', NULL, 1800000, NULL, 1, NULL, 'REGISTERED', 1);

INSERT IGNORE INTO copyright_record
(id, video_id, license_type, license_note, confirmed_by)
VALUES
(1, 1, 'SELF_RECORDED', '课程团队自录教学视频', 1),
(2, 2, 'LINK_ONLY', '仅登记来源，未取得转存授权', 1);

INSERT IGNORE INTO task
(id, video_id, outputs, status, current_step, cost_cents, started_at, finished_at, created_by)
VALUES
(1, 1, 'SUMMARY,CARDS', 'COMPLETED', 'CARDS', 128, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3), 1);

INSERT IGNORE INTO task_step
(id, task_id, step, status, attempt, started_at, finished_at)
VALUES
(1, 1, 'PROBE', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)),
(2, 1, 'EXTRACT_AUDIO', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)),
(3, 1, 'TRANSCRIBE', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)),
(4, 1, 'SEGMENT', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)),
(5, 1, 'SUMMARY', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3)),
(6, 1, 'CARDS', 'OK', 1, CURRENT_TIMESTAMP(3), CURRENT_TIMESTAMP(3));

INSERT IGNORE INTO knowledge_point
(id, video_id, parent_id, code, level, title, summary, start_ms, end_ms, order_no, confidence)
VALUES
(1, 1, NULL, '1', 1, '环境搭建与第一个程序', '安装解释器并运行 Hello World', 0, 240000, 1, 0.950),
(2, 1, 1, '1.1', 2, '安装 Python 解释器', NULL, 0, 120000, 1, 0.920),
(3, 1, 1, '1.2', 2, '运行第一个脚本', NULL, 120000, 240000, 2, 0.880),
(4, 1, NULL, '2', 1, '变量与基本类型', '整数、浮点数、字符串与布尔值', 240000, 600000, 2, 0.910);

INSERT IGNORE INTO transcript_sentence
(id, video_id, seq, start_ms, end_ms, text, confidence)
VALUES
(1, 1, 1, 5000, 12000, '本节我们先完成 Python 解释器的安装。', 0.960),
(2, 1, 2, 12000, 21000, '安装完成后，打开终端输入 python 就能进入交互环境。', 0.940),
(3, 1, 3, 130000, 142000, '接下来写第一个脚本，输出一行 Hello World。', 0.930),
(4, 1, 4, 250000, 268000, '变量本质上是对内存中对象的引用。', 0.900),
(5, 1, 5, 270000, 292000, '变量的命名要遵循标识符规则，不能以数字开头。', 0.900),
(6, 1, 6, 292000, 320000, '字符串可以用单引号或双引号，两者没有区别。', 0.900),
(7, 1, 7, 330000, 360000, '课程第一部分到这里结束，我们回顾一下。', 0.900),
(8, 1, 8, 400000, 430000, '第二部分讲流程控制，先看条件语句。', 0.900),
(9, 1, 9, 430000, 470000, 'if 语句后面跟一个条件表达式和一个代码块。', 0.900),
(10, 1, 10, 470000, 510000, '缩进在 Python 里是语法的一部分，不是代码风格。', 0.900),
(11, 1, 11, 510000, 545000, '循环有两种：for 用于遍历，while 用于条件循环。', 0.900),
(12, 1, 12, 545000, 580000, 'break 跳出整个循环，continue 跳过本次。', 0.900);

INSERT IGNORE INTO output
(id, task_id, video_id, output_type, version, status, content, model_name, model_version, ai_flag)
VALUES
(1, 1, 1, 'SUMMARY', 1, 'OK',
 '{"oneLine":"本节完成 Python 环境搭建并运行第一个脚本。","threeMinute":["安装解释器","进入交互环境","输出 Hello World"],"chapters":[{"code":"1","title":"环境搭建与第一个程序","points":["下载并安装解释器","配置环境变量"]}]}',
 'demo-model', 'v0', 1),
(2, 1, 1, 'CARDS', 1, 'OK',
 '{"total":2}', 'demo-model', 'v0', 1);

INSERT IGNORE INTO output_item
(id, output_id, knowledge_point_id, sentence_id, item_type, title, content, start_ms, end_ms, evidence_text)
VALUES
(1, 1, 1, 1, 'POINT', '解释器安装', '需要先安装 Python 解释器才能运行代码。', 5000, 12000, '本节我们先完成 Python 解释器的安装。'),
(2, 2, 2, 3, 'CARD', '第一个脚本', 'print("Hello World")', 130000, 142000, '接下来写第一个脚本，输出一行 Hello World。'),
(3, 2, 4, 4, 'TERM', '变量', '变量是对内存中对象的引用。', 250000, 268000, '变量本质上是对内存中对象的引用。');

-- PPT 产出样例（第三类产出）
INSERT IGNORE INTO output
(id, task_id, video_id, output_type, version, status, content, file_path, model_name, model_version, ai_flag)
VALUES
(3, 1, 1, 'PPT', 1, 'OK',
 '{"title":"Python 入门第一讲","template":"campus-blue","pageCount":4,"slides":[{"page":1,"type":"COVER","title":"Python 入门第一讲"},{"page":2,"type":"TOC","title":"目录","points":["环境搭建与第一个程序","变量与基本类型"]},{"page":3,"type":"CONTENT","title":"环境搭建与第一个程序","points":["安装解释器","配置环境变量","运行第一个脚本"]},{"page":4,"type":"SUMMARY","title":"小结","points":["变量是对内存中对象的引用"]}]}',
 NULL, 'demo-model', 'v0', 1);

INSERT IGNORE INTO output_item
(id, output_id, knowledge_point_id, sentence_id, item_type, title, content, start_ms, end_ms, evidence_text, page_no)
VALUES
(4, 3, 1, 1, 'SLIDE', '环境搭建与第一个程序', '安装解释器 → 配置环境变量 → 运行第一个脚本', 0, 240000, '本节我们先完成 Python 解释器的安装。', 3),
(5, 3, 4, 4, 'SLIDE', '变量与基本类型', '整数、浮点数、字符串、布尔值', 240000, 600000, '变量本质上是对内存中对象的引用。', 4);

-- 调用日志样例：与上面任务 1 的 128 分成本保持一致
INSERT IGNORE INTO api_call_log
(id, task_id, provider, model, model_version, purpose, request_params, input_tokens, output_tokens, audio_ms, duration_ms, cost_cents, status)
VALUES
(1, 1, 'demo-asr', 'whisper-v3', 'v1', 'ASR', '{"language":"zh"}', NULL, NULL, 600000, 24000, 96, 'OK'),
(2, 1, 'demo-llm', 'demo-chat', 'v0', 'SUMMARY', '{"temperature":0.3}', 3200, 800, NULL, 12000, 32, 'OK');

-- 演示账号（密码均为 admin123，BCrypt 已哈希）
INSERT IGNORE INTO sys_user (id, username, password_hash, role)
VALUES
(1, 'admin', '$2a$10$fF6rWFB42u.NXoREo4DPhO85iGC708KL3fWk8ALs6j4xZGHz4.07y', 'ADMIN'),
(2, 'student', '$2a$10$fF6rWFB42u.NXoREo4DPhO85iGC708KL3fWk8ALs6j4xZGHz4.07y', 'STUDENT');
