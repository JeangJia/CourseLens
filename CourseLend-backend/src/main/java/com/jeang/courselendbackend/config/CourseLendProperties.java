package com.jeang.courselendbackend.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * courselens.* 业务配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "courselens")
public class CourseLendProperties {

    /** 上传根目录 */
    private String uploadDir = "./data/uploads";

    /** 薄 Python AI 服务配置（本阶段未启用） */
    private Ai ai = new Ai();

    /** 登录鉴权 */
    private Auth auth = new Auth();

    /** 大模型（默认走本地 Ollama，OpenAI 兼容端点） */
    private Llm llm = new Llm();

    @Data
    public static class Ai {
        private String baseUrl = "http://127.0.0.1:8000";
        private long timeoutMs = 600_000L;
        /** 音频等中间产物目录，需与 Python 侧 AI_WORK_DIR 保持一致 */
        private String workDir = "./data/ai";
    }

    @Data
    public static class Auth {
        /** HS256 密钥，长度至少 32 字节；生产环境务必通过环境变量覆盖 */
        private String secret = "CourseLens-Demo-Secret-Key-Change-Me-32Bytes";
        private long expireHours = 168;
    }

    @Data
    public static class Llm {
        private boolean enabled = true;
        /** Ollama 的 OpenAI 兼容端点；换成商用 API 只改这里 */
        private String baseUrl = "http://127.0.0.1:11434/v1";
        private String model = "qwen2.5:7b";
        private String apiKey = "ollama";
        private long timeoutMs = 300_000L;
        private double temperature = 0.2;
        /** 单次输出上限，防止推理模型把额度耗在思考上 */
        private int maxTokens = 900;
        /** 逐字稿总字数低于该值时一次性送模型，超过则走分块两阶段 */
        private int singleCallChars = 2600;
        /** 单个分块的字符预算 */
        private int chunkChars = 1200;
        /** 最多分几块，防止超长视频把调用次数放大 */
        private int maxChunks = 8;
    }
}
