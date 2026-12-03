package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeang.courselendbackend.client.LlmClient;
import com.jeang.courselendbackend.common.StepSkippedException;
import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.entity.KnowledgePoint;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.OutputItem;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.TranscriptSentence;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.KnowledgePointMapper;
import com.jeang.courselendbackend.mapper.OutputItemMapper;
import com.jeang.courselendbackend.mapper.OutputMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 重点内容抽取：LLM 优先，规则兜底。
 *
 * 长课程按字符预算分块，逐块抽取后合并去重；短课程一次送完。
 * 每张卡片必须绑定真实存在的原文句，否则丢弃。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExtractService {

    private static final int MAX_ITEMS = 30;
    private static final int MAX_PER_POINT = 2;

    private static final Set<String> ALLOWED_TYPES = Set.of("POINT", "CARD", "TERM", "ERROR_POINT");

    private static final Pattern DEFINITION = Pattern.compile(
            "^(.{2,12}?)(是指|指的是|称为|叫做|定义为|本质上|就是)(.+)$");

    private static final String SYSTEM_PROMPT =
            "你是课程复习助手。只能使用用户提供的原文句，禁止编造。只输出 JSON。";

    private static final String TASK_PROMPT = """
            请抽取可复习的重点，输出 JSON：
            {"items":[{"type":"TERM|CARD|ERROR_POINT","title":"短标题","content":"要点正文","sentenceId":12}]}
            要求：
            1. sentenceId 必须取自上面逐字稿列出的句子编号，否则该条会被丢弃；
            2. type 只能是 TERM（名词解释）、CARD（重点卡）、ERROR_POINT（易错点）；
            3. 输出 6-10 条，尽量覆盖每一个章节；
            4. title 不超过 12 字，content 不超过 40 字，用原文改写；
            5. 只输出 JSON。
            """;

    private final KnowledgePointMapper knowledgePointMapper;
    private final OutputMapper outputMapper;
    private final OutputItemMapper outputItemMapper;
    private final TranscriptService transcriptService;
    private final GenerationSupport support;
    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;
    private final CourseLendProperties properties;

    @Transactional
    public void generate(Task task, Video video) {
        String strategy = task.getStrategy() == null ? "auto" : task.getStrategy();

        if ("rule".equals(strategy)) {
            ruleGenerate(task, video);
            return;
        }
        if (!llmClient.enabled()) {
            if ("llm".equals(strategy)) {
                throw new StepSkippedException("LLM 未启用，llm 对照组无法执行");
            }
            ruleGenerate(task, video);
            return;
        }
        if ("llm".equals(strategy)) {
            try {
                llmGenerate(task, video);
            } catch (StepSkippedException e) {
                throw e;
            } catch (Exception e) {
                throw new StepSkippedException("LLM 抽取失败：" + e.getMessage());
            }
            return;
        }

        try {
            llmGenerate(task, video);
        } catch (Exception e) {
            log.warn("LLM 重点抽取失败，回退规则版: {}", e.toString(), e);
            ruleGenerate(task, video);
        }
    }

    /* ------------------------------------------------------------ LLM */

    private void llmGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法抽取重点");
        }
        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        if (sentences.isEmpty()) {
            throw new StepSkippedException("缺少逐字稿，无法抽取重点");
        }

        Map<Long, TranscriptSentence> byId = new HashMap<>();
        sentences.forEach(s -> byId.put(s.getId(), s));

        int totalChars = sentences.stream().mapToInt(this::len).sum();
        boolean chunked = totalChars > properties.getLlm().getSingleCallChars();
        List<List<TranscriptSentence>> chunks = chunked
                ? chunk(sentences) : List.of(sentences);

        List<OutputItem> items = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int dropped = 0;
        int textMatched = 0;

        for (List<TranscriptSentence> chunk : chunks) {
            String prompt = buildPrompt(all, chunk);
            String json = llmClient.chatJson(task.getId(), "EXTRACT", SYSTEM_PROMPT, prompt);
            JsonNode root = readTree(json);

            JsonNode itemsNode = root.path("items");
            if (!itemsNode.isArray()) {
                continue;
            }
            for (JsonNode node : itemsNode) {
                if (items.size() >= MAX_ITEMS) {
                    break;
                }
                long value = node.path("sentenceId").asLong(0L);
                TranscriptSentence sentence = null;
                if (value >= 1 && value <= chunk.size()) {
                    sentence = chunk.get((int) value - 1);
                } else if (value > 0) {
                    // 模型有时会把"开始毫秒"填进来，按时间兜底匹配
                    sentence = chunk.stream()
                            .filter(s -> s.getStartMs() != null && s.getStartMs() == value)
                            .findFirst().orElse(null);
                }
                String content = text(node, "content");
                if (sentence == null && StringUtils.hasText(content)) {
                    // 引用失效时按文本重合度找回原文句，确保每条仍有可核查依据
                    sentence = matchByText(content, chunk);
                    if (sentence != null) {
                        textMatched++;
                    }
                }
                if (sentence == null || !StringUtils.hasText(content)) {
                    dropped++;
                    continue;
                }
                String type = text(node, "type");
                if (!ALLOWED_TYPES.contains(type)) {
                    type = "CARD";
                }
                String title = text(node, "title");
                String key = sentence.getId() + "|" + title;
                if (!seen.add(key)) {
                    continue;
                }

                OutputItem item = new OutputItem();
                item.setSentenceId(sentence.getId());
                item.setItemType(type);
                item.setTitle(StringUtils.hasText(title) ? title
                        : sentence.getText().substring(0, Math.min(12, sentence.getText().length())));
                item.setContent(content);
                item.setStartMs(sentence.getStartMs());
                item.setEndMs(sentence.getEndMs());
                item.setEvidenceText(sentence.getText());
                items.add(item);
            }
        }

        if (items.isEmpty()) {
            throw new IllegalStateException("模型输出没有可校验的原文依据，已丢弃 " + dropped + " 条");
        }

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("total", items.size());
        content.put("strategy", chunked ? "llm-chunked" : "llm");
        content.put("chunks", chunks.size());
        content.put("droppedItems", dropped);
        content.put("textMatched", textMatched);

        persist(task, video, content, items, llmClient.model(), chunked ? "llm-chunked" : "llm");
        log.info("LLM 重点抽取完成 taskId={}, items={}, chunks={}, dropped={}, textMatched={}",
                task.getId(), items.size(), chunks.size(), dropped, textMatched);
    }

    /**
     * 按最长公共子串找回原文句，阈值 6 个字，避免误配。
     */
    private TranscriptSentence matchByText(String content, List<TranscriptSentence> chunk) {
        TranscriptSentence best = null;
        int bestScore = 0;
        for (TranscriptSentence sentence : chunk) {
            int score = commonLength(content, sentence.getText());
            if (score > bestScore) {
                bestScore = score;
                best = sentence;
            }
        }
        return bestScore >= 6 ? best : null;
    }

    private int commonLength(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int best = 0;
        int[] prev = new int[b.length() + 1];
        for (int i = 1; i <= a.length(); i++) {
            int[] curr = new int[b.length() + 1];
            for (int j = 1; j <= b.length(); j++) {
                if (a.charAt(i - 1) == b.charAt(j - 1)) {
                    curr[j] = prev[j - 1] + 1;
                    best = Math.max(best, curr[j]);
                }
            }
            prev = curr;
        }
        return best;
    }

    private List<List<TranscriptSentence>> chunk(List<TranscriptSentence> sentences) {
        int budget = properties.getLlm().getChunkChars();
        int max = Math.max(1, properties.getLlm().getMaxChunks());

        List<List<TranscriptSentence>> chunks = new ArrayList<>();
        List<TranscriptSentence> current = new ArrayList<>();
        int chars = 0;

        for (TranscriptSentence sentence : sentences) {
            if (!current.isEmpty() && chars + len(sentence) > budget) {
                chunks.add(current);
                current = new ArrayList<>();
                chars = 0;
            }
            current.add(sentence);
            chars += len(sentence);
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }

        if (chunks.size() > max) {
            List<TranscriptSentence> tail = new ArrayList<>();
            for (int i = max - 1; i < chunks.size(); i++) {
                tail.addAll(chunks.get(i));
            }
            List<List<TranscriptSentence>> merged = new ArrayList<>(chunks.subList(0, max - 1));
            merged.add(tail);
            return merged;
        }
        return chunks;
    }

    private String buildPrompt(List<KnowledgePoint> points, List<TranscriptSentence> sentences) {
        StringBuilder sb = new StringBuilder();
        sb.append("【知识点】\n");
        for (KnowledgePoint point : points) {
            sb.append("- ").append(point.getCode()).append(' ')
                    .append(point.getTitle()).append('\n');
        }

        sb.append("\n【逐字稿】格式：行号|开始毫秒|原文（sentenceId 请填行号，从 1 开始）\n");
        int index = 1;
        for (TranscriptSentence s : sentences) {
            sb.append(index++).append('|').append(s.getStartMs()).append('|')
                    .append(s.getText()).append('\n');
        }

        sb.append('\n').append(TASK_PROMPT);
        return sb.toString();
    }

    /* ------------------------------------------------------------ 规则版 */

    private void ruleGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法抽取重点");
        }

        List<KnowledgePoint> points = all.stream().filter(k -> k.getLevel() == 2).toList();
        if (points.isEmpty()) {
            points = all;
        }

        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        List<OutputItem> items = new ArrayList<>();

        for (KnowledgePoint point : points) {
            if (items.size() >= MAX_ITEMS) {
                break;
            }
            List<TranscriptSentence> ranged = support.inRange(
                    sentences, point.getStartMs(), point.getEndMs());
            if (ranged.isEmpty()) {
                continue;
            }

            List<OutputItem> local = new ArrayList<>();
            for (TranscriptSentence s : ranged) {
                Matcher m = DEFINITION.matcher(s.getText().trim());
                if (m.find()) {
                    local.add(buildItem(point, s, "TERM", m.group(1).trim(), s.getText()));
                    break;
                }
            }
            TranscriptSentence best = ranged.stream()
                    .max((a, b) -> Integer.compare(len(a), len(b)))
                    .orElse(null);
            if (best != null && local.size() < MAX_PER_POINT) {
                local.add(buildItem(point, best, "CARD", point.getTitle(), best.getText()));
            }

            for (OutputItem item : local) {
                if (items.size() >= MAX_ITEMS) {
                    break;
                }
                items.add(item);
            }
        }

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("total", items.size());
        content.put("strategy", "rule");

        persist(task, video, content, items, "rule-extractive", "rule");
        log.info("规则版重点抽取完成 taskId={}, items={}", task.getId(), items.size());
    }

    private OutputItem buildItem(KnowledgePoint point, TranscriptSentence sentence,
                                 String type, String title, String content) {
        OutputItem item = new OutputItem();
        item.setKnowledgePointId(point.getId());
        item.setSentenceId(sentence.getId());
        item.setItemType(type);
        item.setTitle(title);
        item.setContent(content);
        item.setStartMs(sentence.getStartMs());
        item.setEndMs(sentence.getEndMs());
        item.setEvidenceText(sentence.getText());
        return item;
    }

    /* ------------------------------------------------------------ 公共 */

    private void persist(Task task, Video video, Map<String, Object> content,
                         List<OutputItem> items, String modelName, String strategy) {
        support.clearPrevious(task.getId(), "CARDS");

        Output output = new Output();
        output.setTaskId(task.getId());
        output.setVideoId(video.getId());
        output.setOutputType("CARDS");
        output.setVersion(1);
        output.setStatus("OK");
        output.setContent(toJson(content));
        output.setModelName(modelName);
        output.setModelVersion(strategy);
        output.setAiFlag(true);
        outputMapper.insert(output);

        for (OutputItem item : items) {
            item.setOutputId(output.getId());
            outputItemMapper.insert(item);
        }
    }

    private List<KnowledgePoint> loadKnowledgePoints(Long videoId) {
        return knowledgePointMapper.selectList(Wrappers.<KnowledgePoint>lambdaQuery()
                .eq(KnowledgePoint::getVideoId, videoId)
                .orderByAsc(KnowledgePoint::getOrderNo));
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("模型输出不是合法 JSON");
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText().trim() : "";
    }

    private int len(TranscriptSentence s) {
        return s.getText() == null ? 0 : s.getText().length();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("重点卡序列化失败", e);
        }
    }
}
