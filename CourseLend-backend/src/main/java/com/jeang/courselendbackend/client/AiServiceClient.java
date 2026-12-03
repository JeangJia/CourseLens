package com.jeang.courselendbackend.client;

import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.dto.ai.AiExtractResult;
import com.jeang.courselendbackend.dto.ai.AiProbeResult;
import com.jeang.courselendbackend.dto.ai.AiRenderResult;
import com.jeang.courselendbackend.dto.ai.AiTranscribeResult;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 薄 Python 服务的内网客户端。只做传输，不做业务判断。
 */
@Component
public class AiServiceClient {

    private final RestClient restClient;

    public AiServiceClient(CourseLendProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofMillis(properties.getAi().getTimeoutMs()));

        this.restClient = RestClient.builder()
                .baseUrl(properties.getAi().getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public AiProbeResult probe(String path) {
        Map<String, Object> body = new HashMap<>();
        body.put("path", path);
        return restClient.post()
                .uri("/internal/probe")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AiProbeResult.class);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> health() {
        return restClient.get().uri("/health").retrieve().body(Map.class);
    }

    public AiExtractResult extractAudio(String videoPath, String outDir, boolean segment) {
        Map<String, Object> body = new HashMap<>();
        body.put("video_path", videoPath);
        body.put("out_dir", outDir);
        body.put("segment", segment);
        return restClient.post()
                .uri("/internal/extract-audio")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AiExtractResult.class);
    }

    public AiRenderResult renderPptx(String outlineJson, String outDir, String template) {
        Map<String, Object> body = new HashMap<>();
        body.put("outline_json", outlineJson);
        body.put("out_dir", outDir);
        body.put("template", template);
        return restClient.post()
                .uri("/internal/render-pptx")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AiRenderResult.class);
    }

    /**
     * 本地语音识别（faster-whisper），prompt 用于术语偏置。
     */
    public AiTranscribeResult transcribe(String audioPath, String prompt) {
        Map<String, Object> body = new HashMap<>();
        body.put("audio_path", audioPath);
        if (prompt != null && !prompt.isBlank()) {
            body.put("prompt", prompt);
        }
        return restClient.post()
                .uri("/internal/transcribe")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AiTranscribeResult.class);
    }
}
