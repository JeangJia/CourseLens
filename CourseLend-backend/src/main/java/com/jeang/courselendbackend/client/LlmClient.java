package com.jeang.courselendbackend.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.service.ApiCallLogService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容的大模型客户端。
 *
 * 同一个实现可以指向 Ollama、DeepSeek、通义、OpenAI——
 * 只改 courselens.llm.* 配置，业务代码不动。
 *
 * 模型（尤其是小模型和推理模型）经常返回不合法的 JSON，
 * 这里统一做一次重试，并把每次调用写进台账。
 */
@Slf4j
@Component
public class LlmClient {

    private static final String STRICT_HINT = "\n再次强调：只输出严格合法的 JSON，不要任何解释文字或代码块。";

    private final CourseLendProperties properties;
    private final ObjectMapper objectMapper;
    private final ApiCallLogService apiCallLogService;
    private final RestClient restClient;

    public LlmClient(CourseLendProperties properties,
                     ObjectMapper objectMapper,
                     ApiCallLogService apiCallLogService) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.apiCallLogService = apiCallLogService;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofMillis(properties.getLlm().getTimeoutMs()));

        this.restClient = RestClient.builder()
                .baseUrl(properties.getLlm().getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    public boolean enabled() {
        return properties.getLlm().isEnabled();
    }

    public String model() {
        return properties.getLlm().getModel();
    }

    /**
     * 返回模型输出的 JSON 字符串；第一次不合格会用更严格的提示重试一次。
     */
    public String chatJson(Long taskId, String purpose, String systemPrompt, String userPrompt) {
        String first = call(taskId, purpose, systemPrompt, userPrompt);
        if (isValidJson(first)) {
            return first;
        }
        // 输出被截断时，补齐缺失的括号往往就能救回来
        String repaired = repair(first);
        if (isValidJson(repaired)) {
            log.warn("模型输出被截断，已自动补齐括号 purpose={}", purpose);
            return repaired;
        }

        log.warn("首次返回非法 JSON，原始内容前 300 字：{}", truncate(first));
        log.warn("模型返回不是合法 JSON，重试一次 purpose={}", purpose);
        String second = call(taskId, purpose + "_RETRY", systemPrompt, userPrompt + STRICT_HINT);
        if (isValidJson(second)) {
            return second;
        }
        String repairedSecond = repair(second);
        if (isValidJson(repairedSecond)) {
            log.warn("重试输出被截断，已自动补齐括号 purpose={}", purpose);
            return repairedSecond;
        }
        log.warn("重试仍非法，原始内容前 300 字：{}", truncate(second));
        throw new IllegalStateException("模型未返回合法 JSON");
    }

    /**
     * 补齐被截断的 JSON：按栈配对，把缺少的闭合符号补在末尾。
     */
    private String repair(String json) {
        if (json == null || json.isEmpty()) {
            return json;
        }
        StringBuilder sb = new StringBuilder();
        Deque<Character> stack = new ArrayDeque<>();
        boolean inString = false;
        boolean escape = false;

        for (char c : json.toCharArray()) {
            if (escape) {
                sb.append(c);
                escape = false;
                continue;
            }
            if (c == '\\') {
                sb.append(c);
                escape = true;
                continue;
            }
            if (c == '"') {
                inString = !inString;
                sb.append(c);
                continue;
            }
            if (!inString) {
                if (c == '{' || c == '[') {
                    stack.push(c);
                } else if (c == '}' || c == ']') {
                    if (!stack.isEmpty()) {
                        stack.pop();
                    }
                }
            }
            sb.append(c);
        }

        if (inString) {
            sb.append('"');
        }
        while (!stack.isEmpty()) {
            sb.append(stack.pop() == '{' ? '}' : ']');
        }
        return sb.toString();
    }

    private String truncate(String text) {
        if (text == null) {
            return "<null>";
        }
        String flat = text.replace("\n", "\\n");
        return flat.length() <= 300 ? flat : flat.substring(0, 300) + "…";
    }

    private String call(Long taskId, String purpose, String systemPrompt, String userPrompt) {
        double temperature = properties.getLlm().getTemperature();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model());
        body.put("temperature", temperature);
        body.put("max_tokens", properties.getLlm().getMaxTokens());
        body.put("stream", false);
        // 让服务端按 JSON 语法约束解码，能显著减少跑格式
        body.put("response_format", Map.of("type", "json_object"));
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));

        long start = System.currentTimeMillis();
        try {
            String raw = restClient.post()
                    .uri("/chat/completions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> {
                        if (StringUtils.hasText(properties.getLlm().getApiKey())) {
                            headers.setBearerAuth(properties.getLlm().getApiKey());
                        }
                    })
                    .body(body)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(raw == null ? "{}" : raw);
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            int promptTokens = root.path("usage").path("prompt_tokens").asInt(0);
            int completionTokens = root.path("usage").path("completion_tokens").asInt(0);

            apiCallLogService.record(taskId, provider(), model(), purpose,
                    Map.of("temperature", temperature), promptTokens, completionTokens,
                    (int) (System.currentTimeMillis() - start), 0, "OK");

            log.info("LLM 调用完成 purpose={}, prompt={}, completion={}, {}ms",
                    purpose, promptTokens, completionTokens,
                    System.currentTimeMillis() - start);

            return extractJson(content);
        } catch (Exception e) {
            apiCallLogService.record(taskId, provider(), model(), purpose,
                    Map.of("temperature", temperature), null, null,
                    (int) (System.currentTimeMillis() - start), 0, "FAILED");
            throw new IllegalStateException("模型调用失败：" + e.getMessage(), e);
        }
    }

    private boolean isValidJson(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        try {
            objectMapper.readTree(text);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private String provider() {
        String url = properties.getLlm().getBaseUrl();
        if (url.contains("11434")) {
            return "ollama";
        }
        return "openai-compatible";
    }

    /**
     * 模型经常把 JSON 包在 ```json 里，或前后带解释文字，这里统一剥掉。
     */
    private String extractJson(String content) {
        if (!StringUtils.hasText(content)) {
            throw new IllegalStateException("模型返回为空");
        }
        String text = content.trim();

        int fence = text.indexOf("```");
        if (fence >= 0) {
            int start = text.indexOf('\n', fence);
            int end = text.lastIndexOf("```");
            if (start > 0 && end > start) {
                text = text.substring(start + 1, end).trim();
            }
        }

        int first = text.indexOf('{');
        int last = text.lastIndexOf('}');
        if (first >= 0 && last > first) {
            return text.substring(first, last + 1);
        }
        return text;
    }
}
