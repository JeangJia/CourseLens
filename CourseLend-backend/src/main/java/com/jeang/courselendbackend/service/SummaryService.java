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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 三级总结。
 *
 * 短文本一次性送模型；长文本走两阶段压缩（PQ2 方案）：
 *   1) 按章节分块，逐块让模型产出章节要点（每块只喂该章节的原文）
 *   2) 把各章节要点汇总，生成一句话概括与三分钟要点
 *
 * 两阶段的输入都远小于全文，因此 25 分钟以上的课程不会撑爆上下文，
 * 也不会因为"均匀抽样"而丢掉中间细节。
 *
 * 模型不可用或输出不合格时回退抽取式规则版（论文里的对照基线）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SummaryService {

    private static final int THREE_MINUTE_LIMIT = 5;
    private static final int POINTS_PER_CHAPTER = 2;
    private static final int CHAPTERS_PER_CHUNK = 6;

    private static final String SYSTEM_PROMPT =
            "你是课程笔记助手。只能使用用户提供的原文句，禁止编造事实。只输出 JSON，不要解释。";

    private static final String FULL_PROMPT = """
            请基于上面的知识点与逐字稿生成三级总结，输出 JSON：
            {"oneLine":"一句话概括","threeMinute":["要点1","要点2"],"chapters":[{"code":"1","title":"章节标题","points":[{"text":"要点","sentenceId":12}]}]}
            要求：
            1. 每条 point 必须带 sentenceId，且只能取自逐字稿列出的句子编号；
            2. 只改写原文，不得新增原文没有的信息；
            3. 每章 2-3 条，每条不超过 30 个汉字，总条目不超过 12 条；
            4. 只输出 JSON。
            """;

    private static final String CHUNK_PROMPT = """
            请针对上面列出的章节生成要点，输出 JSON：
            {"chapters":[{"code":"1","title":"章节标题","points":[{"text":"要点","sentenceId":12}]}]}
            要求：
            1. 每个章节 2 条要点；
            2. sentenceId 必须取自逐字稿列出的句子编号；
            3. 每条 text 不超过 30 个汉字，只改写原文，不新增事实；
            4. 整个输出不超过 400 字；
            5. 只输出 JSON。
            """;

    private static final String MERGE_PROMPT = """
            下面是一节课各章节的要点。请做全局概括，输出 JSON：
            {"oneLine":"一句话概括整节课","threeMinute":["要点1","要点2","要点3"]}
            要求：
            1. threeMinute 输出 3-5 条，覆盖不同章节，不要重复；
            2. 不要输出 chapters 字段；
            3. 只输出 JSON。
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
            runLlmOnly(task, video);
            return;
        }

        try {
            llmGenerate(task, video);
        } catch (Exception e) {
            log.warn("LLM 总结失败，回退规则版: {}", e.toString(), e);
            ruleGenerate(task, video);
        }
    }

    private void runLlmOnly(Task task, Video video) {
        try {
            llmGenerate(task, video);
        } catch (StepSkippedException e) {
            throw e;
        } catch (Exception e) {
            throw new StepSkippedException("LLM 生成失败：" + e.getMessage());
        }
    }

    /* ------------------------------------------------------------ LLM */

    private void llmGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法生成总结");
        }
        List<KnowledgePoint> chapters = levelOne(all);
        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        if (sentences.isEmpty()) {
            throw new StepSkippedException("缺少逐字稿，无法生成总结");
        }

        Map<Long, TranscriptSentence> byId = new HashMap<>();
        sentences.forEach(s -> byId.put(s.getId(), s));

        int totalChars = sentences.stream().mapToInt(this::len).sum();
        int threshold = properties.getLlm().getSingleCallChars();
        boolean twoStage = totalChars > threshold && chapters.size() > 1;

        GenResult result = twoStage
                ? twoStagePass(task, chapters, sentences, byId)
                : singlePass(task, chapters, sentences, byId);

        if (result.items.isEmpty()) {
            throw new IllegalStateException("模型输出没有可校验的原文依据");
        }

        String oneLine = StringUtils.hasText(result.oneLine)
                ? result.oneLine.trim()
                : "本节共 " + result.chapters.size() + " 个章节，详见分章要点。";

        List<String> threeMinute = result.threeMinute.isEmpty()
                ? fallbackThreeMinute(result.chapters)
                : result.threeMinute;

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("oneLine", oneLine);
        content.put("threeMinute", threeMinute);
        content.put("chapters", result.chapters);
        content.put("strategy", twoStage ? "llm-two-stage" : "llm");
        content.put("inputChars", totalChars);
        content.put("droppedPoints", result.dropped);

        persist(task, video, content, result.items, llmClient.model(),
                twoStage ? "llm-two-stage" : "llm");

        log.info("LLM 总结完成 taskId={}, twoStage={}, chapters={}, items={}, dropped={}",
                task.getId(), twoStage, result.chapters.size(), result.items.size(), result.dropped);
    }

    private GenResult singlePass(Task task, List<KnowledgePoint> chapters,
                                 List<TranscriptSentence> sentences,
                                 Map<Long, TranscriptSentence> byId) {
        String prompt = buildFullPrompt(chapters, sentences);
        String json = llmClient.chatJson(task.getId(), "SUMMARY", SYSTEM_PROMPT, prompt);
        JsonNode root = readTree(json);

        GenResult result = new GenResult();
        collectChapters(root.path("chapters"), byId, result, chapters);
        result.oneLine = text(root, "oneLine");
        result.threeMinute = texts(root.path("threeMinute"));
        return result;
    }

    /**
     * 两阶段：章节分块要点 → 汇总。
     */
    private GenResult twoStagePass(Task task, List<KnowledgePoint> chapters,
                                   List<TranscriptSentence> sentences,
                                   Map<Long, TranscriptSentence> byId) {
        List<List<KnowledgePoint>> chunks = buildChunks(chapters, sentences);
        log.info("总结分块 taskId={}, chapters={}, chunks={}", task.getId(), chapters.size(), chunks.size());

        GenResult result = new GenResult();
        for (List<KnowledgePoint> chunk : chunks) {
            String prompt = buildChunkPrompt(chunk, sentences);
            String json = llmClient.chatJson(task.getId(), "SUMMARY_CHUNK", SYSTEM_PROMPT, prompt);
            collectChapters(readTree(json).path("chapters"), byId, result, chunk);
        }

        if (result.chapters.isEmpty()) {
            throw new IllegalStateException("分块总结没有产出有效章节");
        }

        try {
            String mergeJson = llmClient.chatJson(task.getId(), "SUMMARY_MERGE",
                    SYSTEM_PROMPT, buildMergePrompt(result.chapters));
            JsonNode root = readTree(mergeJson);
            result.oneLine = text(root, "oneLine");
            result.threeMinute = texts(root.path("threeMinute"));
        } catch (Exception e) {
            log.warn("二次汇总失败，改用章节要点兜底: {}", e.getMessage());
        }
        return result;
    }

    private List<List<KnowledgePoint>> buildChunks(List<KnowledgePoint> chapters,
                                                   List<TranscriptSentence> sentences) {
        int budget = properties.getLlm().getChunkChars();
        List<List<KnowledgePoint>> chunks = new ArrayList<>();
        List<KnowledgePoint> current = new ArrayList<>();
        int chars = 0;

        for (KnowledgePoint chapter : chapters) {
            int chapterChars = charsOf(support.inRange(
                    sentences, chapter.getStartMs(), chapter.getEndMs()));
            if (chapterChars == 0) {
                continue;
            }
            if (!current.isEmpty()
                    && (chars + chapterChars > budget || current.size() >= CHAPTERS_PER_CHUNK)) {
                chunks.add(current);
                current = new ArrayList<>();
                chars = 0;
            }
            current.add(chapter);
            chars += chapterChars;
        }
        if (!current.isEmpty()) {
            chunks.add(current);
        }

        // 超过上限时把尾部合并，避免调用次数失控
        int max = Math.max(1, properties.getLlm().getMaxChunks());
        if (chunks.size() > max) {
            List<KnowledgePoint> tail = new ArrayList<>();
            for (int i = max - 1; i < chunks.size(); i++) {
                tail.addAll(chunks.get(i));
            }
            List<List<KnowledgePoint>> merged = new ArrayList<>(chunks.subList(0, max - 1));
            merged.add(tail);
            return merged;
        }
        return chunks;
    }

    private String buildFullPrompt(List<KnowledgePoint> chapters, List<TranscriptSentence> sentences) {
        StringBuilder sb = new StringBuilder();
        appendChapterList(sb, chapters);
        appendSentences(sb, sentences);
        sb.append('\n').append(FULL_PROMPT);
        return sb.toString();
    }

    private String buildChunkPrompt(List<KnowledgePoint> chapters, List<TranscriptSentence> sentences) {
        StringBuilder sb = new StringBuilder();
        appendChapterList(sb, chapters);

        sb.append("\n【逐字稿】格式：句子ID|开始毫秒|原文\n");
        for (KnowledgePoint chapter : chapters) {
            for (TranscriptSentence s : support.inRange(
                    sentences, chapter.getStartMs(), chapter.getEndMs())) {
                sb.append(s.getId()).append('|').append(s.getStartMs()).append('|')
                        .append(s.getText()).append('\n');
            }
        }

        sb.append('\n').append(CHUNK_PROMPT);
        return sb.toString();
    }

    private String buildMergePrompt(List<Map<String, Object>> chapters) {
        StringBuilder sb = new StringBuilder();
        sb.append("【各章节要点】\n");
        for (Map<String, Object> chapter : chapters) {
            sb.append("- ").append(chapter.get("code")).append(' ')
                    .append(chapter.get("title")).append('\n');
            Object points = chapter.get("points");
            if (points instanceof List<?> list) {
                for (Object point : list) {
                    if (point instanceof Map<?, ?> map) {
                        sb.append("  · ").append(map.get("text")).append('\n');
                    }
                }
            }
        }
        sb.append('\n').append(MERGE_PROMPT);
        return sb.toString();
    }

    private void appendChapterList(StringBuilder sb, List<KnowledgePoint> chapters) {
        sb.append("【知识点】\n");
        for (KnowledgePoint chapter : chapters) {
            sb.append("- ").append(chapter.getCode()).append(' ')
                    .append(chapter.getTitle()).append('\n');
        }
    }

    private void appendSentences(StringBuilder sb, List<TranscriptSentence> sentences) {
        sb.append("\n【逐字稿】格式：句子ID|开始毫秒|原文\n");
        for (TranscriptSentence s : sentences) {
            sb.append(s.getId()).append('|').append(s.getStartMs()).append('|')
                    .append(s.getText()).append('\n');
        }
    }

    /**
     * 解析模型返回的 chapters，并把每条的 sentenceId 换成真实时间戳；
     * 找不到对应句子的条目直接丢弃。
     *
     * code / title 以真实知识点为准（模型经常按块重新从 1 编号），
     * 按返回顺序回填，保证跨块不重号。
     */
    private void collectChapters(JsonNode chaptersNode, Map<Long, TranscriptSentence> byId,
                                 GenResult result, List<KnowledgePoint> order) {
        if (chaptersNode == null || !chaptersNode.isArray()) {
            return;
        }
        int index = 0;
        for (JsonNode chapter : chaptersNode) {
            // 模型可能多编几个章节，超出的并入最后一个真实章节
            KnowledgePoint actual = order.isEmpty() ? null
                    : order.get(Math.min(index, order.size() - 1));
            String code = actual != null ? actual.getCode() : text(chapter, "code");
            String title = actual != null ? actual.getTitle() : text(chapter, "title");
            index++;
            List<Map<String, Object>> points = new ArrayList<>();

            JsonNode pointsNode = chapter.path("points");
            if (pointsNode.isArray()) {
                for (JsonNode point : pointsNode) {
                    long sentenceId = point.path("sentenceId").asLong(0L);
                    TranscriptSentence sentence = sentenceId > 0 ? byId.get(sentenceId) : null;
                    if (sentence == null) {
                        result.dropped++;
                        continue;
                    }
                    String content = text(point, "text");
                    if (!StringUtils.hasText(content)) {
                        content = sentence.getText();
                    }
                    points.add(Map.of(
                            "text", content,
                            "startMs", sentence.getStartMs(),
                            "sentenceId", sentence.getId()));

                    OutputItem item = new OutputItem();
                    item.setSentenceId(sentence.getId());
                    item.setItemType("POINT");
                    item.setTitle(StringUtils.hasText(title) ? title : code);
                    item.setContent(content);
                    item.setStartMs(sentence.getStartMs());
                    item.setEndMs(sentence.getEndMs());
                    item.setEvidenceText(sentence.getText());
                    result.items.add(item);
                }
            }

            if (!points.isEmpty()) {
                Map<String, Object> existing = null;
                for (Map<String, Object> node : result.chapters) {
                    if (String.valueOf(node.get("code")).equals(String.valueOf(code))) {
                        existing = node;
                        break;
                    }
                }
                if (existing == null) {
                    Map<String, Object> node = new LinkedHashMap<>();
                    node.put("code", code);
                    node.put("title", title);
                    node.put("points", points);
                    result.chapters.add(node);
                } else {
                    @SuppressWarnings("unchecked")
                    List<Map<String, Object>> merged =
                            (List<Map<String, Object>>) existing.get("points");
                    merged.addAll(points);
                }
            }
        }
    }

    private List<String> fallbackThreeMinute(List<Map<String, Object>> chapters) {
        List<String> result = new ArrayList<>();
        for (Map<String, Object> chapter : chapters) {
            Object points = chapter.get("points");
            if (points instanceof List<?> list && !list.isEmpty()
                    && list.get(0) instanceof Map<?, ?> first) {
                result.add(String.valueOf(first.get("text")));
            }
            if (result.size() >= THREE_MINUTE_LIMIT) {
                break;
            }
        }
        return result;
    }

    /* ------------------------------------------------------------ 规则版 */

    private void ruleGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法生成总结");
        }
        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        List<KnowledgePoint> chapters = levelOne(all);

        String oneLine = "本节共 " + chapters.size() + " 个章节、"
                + all.size() + " 个知识点，重点围绕「"
                + chapters.get(0).getTitle() + "」等主题展开。";

        List<String> threeMinute = sentences.stream()
                .sorted((a, b) -> Integer.compare(len(b), len(a)))
                .limit(THREE_MINUTE_LIMIT)
                .sorted((a, b) -> Integer.compare(a.getStartMs(), b.getStartMs()))
                .map(TranscriptSentence::getText)
                .toList();

        List<Map<String, Object>> chapterJson = new ArrayList<>();
        List<OutputItem> items = new ArrayList<>();

        for (KnowledgePoint chapter : chapters) {
            List<Map<String, Object>> points = new ArrayList<>();
            List<TranscriptSentence> picked = support.inRange(
                            sentences, chapter.getStartMs(), chapter.getEndMs()).stream()
                    .sorted((a, b) -> Integer.compare(len(b), len(a)))
                    .limit(POINTS_PER_CHAPTER)
                    .sorted((a, b) -> Integer.compare(a.getStartMs(), b.getStartMs()))
                    .toList();

            for (TranscriptSentence s : picked) {
                points.add(Map.of(
                        "text", s.getText(),
                        "startMs", s.getStartMs(),
                        "sentenceId", s.getId()));

                OutputItem item = new OutputItem();
                item.setKnowledgePointId(chapter.getId());
                item.setSentenceId(s.getId());
                item.setItemType("POINT");
                item.setTitle(chapter.getTitle());
                item.setContent(s.getText());
                item.setStartMs(s.getStartMs());
                item.setEndMs(s.getEndMs());
                item.setEvidenceText(s.getText());
                items.add(item);
            }

            Map<String, Object> node = new LinkedHashMap<>();
            node.put("code", chapter.getCode());
            node.put("title", chapter.getTitle());
            node.put("points", points);
            chapterJson.add(node);
        }

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("oneLine", oneLine);
        content.put("threeMinute", threeMinute);
        content.put("chapters", chapterJson);
        content.put("strategy", "rule");

        persist(task, video, content, items, "rule-extractive", "rule");
        log.info("规则版总结完成 taskId={}, chapters={}, items={}",
                task.getId(), chapters.size(), items.size());
    }

    /* ------------------------------------------------------------ 公共 */

    private void persist(Task task, Video video, Map<String, Object> content,
                         List<OutputItem> items, String modelName, String strategy) {
        support.clearPrevious(task.getId(), "SUMMARY");

        Output output = new Output();
        output.setTaskId(task.getId());
        output.setVideoId(video.getId());
        output.setOutputType("SUMMARY");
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

    private List<KnowledgePoint> levelOne(List<KnowledgePoint> all) {
        List<KnowledgePoint> chapters = all.stream().filter(k -> k.getLevel() == 1).toList();
        return chapters.isEmpty() ? all : chapters;
    }

    private JsonNode readTree(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("模型输出不是合法 JSON");
        }
    }

    private String text(JsonNode node, String field) {
        return text(node, field, null);
    }

    private String text(JsonNode node, String field, String fallback) {
        JsonNode value = node.path(field);
        String text = value.isTextual() ? value.asText().trim() : "";
        return StringUtils.hasText(text) ? text : fallback;
    }

    private List<String> texts(JsonNode array) {
        List<String> result = new ArrayList<>();
        if (array == null || !array.isArray()) {
            return result;
        }
        for (JsonNode node : array) {
            String text = node.asText("").trim();
            if (!text.isEmpty()) {
                result.add(text);
            }
        }
        return result;
    }

    private int charsOf(List<TranscriptSentence> sentences) {
        return sentences.stream().mapToInt(this::len).sum();
    }

    private int len(TranscriptSentence s) {
        return s.getText() == null ? 0 : s.getText().length();
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("总结序列化失败", e);
        }
    }

    private static class GenResult {
        private final List<Map<String, Object>> chapters = new ArrayList<>();
        private final List<OutputItem> items = new ArrayList<>();
        private String oneLine;
        private List<String> threeMinute = new ArrayList<>();
        private int dropped;
    }
}
