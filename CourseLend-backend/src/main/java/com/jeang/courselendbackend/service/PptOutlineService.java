package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeang.courselendbackend.client.LlmClient;
import com.jeang.courselendbackend.common.StepSkippedException;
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
 * PPT 大纲。
 *
 * 大纲由大模型（或规则）生成，pptx 渲染在 Python 侧，尚未接入，
 * 所以产出状态固定为 DEGRADED——前端会提示"渲染待接入"。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PptOutlineService {

    private static final int MAX_CHAPTERS = 8;
    private static final int MAX_SLIDES = 20;

    private static final String SYSTEM_PROMPT =
            "你是课件设计助手。基于给定的知识点设计幻灯片大纲，不要编造知识点。只输出 JSON。";

    private static final String TASK_PROMPT = """
            请设计 PPT 大纲，输出 JSON：
            {"slides":[{"type":"COVER","title":"封面标题"},{"type":"TOC","title":"目录","points":["章节1","章节2"]},{"type":"CONTENT","title":"页标题","points":["要点1","要点2"],"sentenceId":12},{"type":"SUMMARY","title":"小结","points":["结论"]}]}
            要求：
            1. 第一页 COVER，第二页 TOC，最后一页 SUMMARY，中间每章一页 CONTENT；
            2. CONTENT 页尽量带 sentenceId（取自逐字稿句子编号），便于溯源；
            3. 总页数不超过 12 页；
            4. 只输出 JSON。
            """;

    private final KnowledgePointMapper knowledgePointMapper;
    private final OutputMapper outputMapper;
    private final OutputItemMapper outputItemMapper;
    private final TranscriptService transcriptService;
    private final GenerationSupport support;
    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;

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
                throw new StepSkippedException("LLM 大纲失败：" + e.getMessage());
            }
            return;
        }

        try {
            llmGenerate(task, video);
        } catch (Exception e) {
            log.warn("LLM 大纲生成失败，回退规则版: {}", e.toString(), e);
            ruleGenerate(task, video);
        }
    }

    /* ------------------------------------------------------------ LLM */

    private void llmGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法生成 PPT 大纲");
        }
        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        Map<Long, TranscriptSentence> byId = new HashMap<>();
        sentences.forEach(s -> byId.put(s.getId(), s));

        String userPrompt = buildPrompt(all, sentences);
        String json = llmClient.chatJson(task.getId(), "OUTLINE", SYSTEM_PROMPT, userPrompt);

        // 小模型字段类型经常漂移，这里宽松解析，避免一处不匹配就整单失败
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("模型输出不是合法 JSON");
        }
        JsonNode slideNodes = root.isArray() ? root : root.path("slides");
        if (!slideNodes.isArray() || slideNodes.isEmpty()) {
            throw new IllegalStateException("模型没有返回幻灯片");
        }

        List<Map<String, Object>> slides = new ArrayList<>();
        List<OutputItem> items = new ArrayList<>();
        int page = 1;

        for (JsonNode slide : slideNodes) {
            if (page > MAX_SLIDES) {
                break;
            }
            String type = text(slide, "type", "CONTENT");
            String title = text(slide, "title", "第 " + page + " 页");
            List<String> points = texts(slide.path("points"));
            long sentenceId = slide.path("sentenceId").asLong(0L);

            Map<String, Object> node = new LinkedHashMap<>();
            node.put("page", page);
            node.put("type", type);
            node.put("title", title);
            if (!points.isEmpty()) {
                node.put("points", points);
            }
            slides.add(node);

            TranscriptSentence sentence = sentenceId > 0 ? byId.get(sentenceId) : null;
            if (sentence != null && "CONTENT".equals(type)) {
                OutputItem item = new OutputItem();
                item.setSentenceId(sentence.getId());
                item.setItemType("SLIDE");
                item.setTitle(title);
                item.setContent(points.isEmpty() ? sentence.getText() : String.join(" / ", points));
                item.setStartMs(sentence.getStartMs());
                item.setEndMs(sentence.getEndMs());
                item.setEvidenceText(sentence.getText());
                item.setPageNo(page);
                items.add(item);
            }
            page++;
        }

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("title", video.getTitle());
        content.put("template", "campus-blue");
        content.put("pageCount", slides.size());
        content.put("slides", slides);
        content.put("strategy", "llm");

        persist(task, video, content, items, llmClient.model(), "llm");
        log.info("LLM 大纲完成 taskId={}, slides={}, evidenceItems={}",
                task.getId(), slides.size(), items.size());
    }

    private String buildPrompt(List<KnowledgePoint> all, List<TranscriptSentence> sentences) {
        List<KnowledgePoint> chapters = all.stream().filter(k -> k.getLevel() == 1).toList();
        if (chapters.isEmpty()) {
            chapters = all;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【章节与知识点】\n");
        for (KnowledgePoint chapter : chapters) {
            sb.append("- ").append(chapter.getCode()).append(' ')
                    .append(chapter.getTitle()).append('\n');
            for (KnowledgePoint child : all) {
                if (chapter.getId().equals(child.getParentId())) {
                    sb.append("  · ").append(child.getCode()).append(' ')
                            .append(child.getTitle()).append('\n');
                }
            }
        }

        sb.append("\n【逐字稿】格式：句子ID|开始毫秒|原文\n");
        int limit = 60;
        int step = Math.max(1, sentences.size() / limit);
        for (int i = 0; i < sentences.size() && i / step < limit; i += step) {
            TranscriptSentence s = sentences.get(i);
            sb.append(s.getId()).append('|').append(s.getStartMs()).append('|')
                    .append(s.getText()).append('\n');
        }

        sb.append('\n').append(TASK_PROMPT);
        return sb.toString();
    }

    /* ------------------------------------------------------------ 规则版 */

    private void ruleGenerate(Task task, Video video) {
        List<KnowledgePoint> all = loadKnowledgePoints(video.getId());
        if (all.isEmpty()) {
            throw new StepSkippedException("缺少知识点，无法生成 PPT 大纲");
        }

        List<KnowledgePoint> chapters = all.stream()
                .filter(k -> k.getLevel() == 1)
                .limit(MAX_CHAPTERS)
                .toList();
        if (chapters.isEmpty()) {
            chapters = all;
        }

        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        List<Map<String, Object>> slides = new ArrayList<>();
        List<OutputItem> items = new ArrayList<>();

        int page = 1;
        slides.add(slide(page++, "COVER", video.getTitle()));

        List<String> toc = chapters.stream().map(KnowledgePoint::getTitle).toList();
        slides.add(slide(page++, "TOC", "目录", toc));

        for (KnowledgePoint chapter : chapters) {
            List<KnowledgePoint> children = all.stream()
                    .filter(k -> chapter.getId().equals(k.getParentId()))
                    .toList();
            List<String> points = children.isEmpty()
                    ? List.of(chapter.getTitle())
                    : children.stream().map(KnowledgePoint::getTitle).toList();

            slides.add(slide(page, "CONTENT", chapter.getTitle(), points));

            TranscriptSentence evidence = support.bestSentence(
                    sentences, chapter.getStartMs(), chapter.getEndMs());
            if (evidence != null) {
                OutputItem item = new OutputItem();
                item.setKnowledgePointId(chapter.getId());
                item.setSentenceId(evidence.getId());
                item.setItemType("SLIDE");
                item.setTitle(chapter.getTitle());
                item.setContent(String.join(" / ", points));
                item.setStartMs(evidence.getStartMs());
                item.setEndMs(evidence.getEndMs());
                item.setEvidenceText(evidence.getText());
                item.setPageNo(page);
                items.add(item);
            }
            page++;
        }

        slides.add(slide(page, "SUMMARY", "小结",
                chapters.stream().limit(3).map(KnowledgePoint::getTitle).toList()));

        Map<String, Object> content = new LinkedHashMap<>();
        content.put("title", video.getTitle());
        content.put("template", "campus-blue");
        content.put("pageCount", slides.size());
        content.put("slides", slides);
        content.put("strategy", "rule");

        persist(task, video, content, items, "rule-outline", "rule");
        log.info("规则版大纲完成 taskId={}, slides={}", task.getId(), slides.size());
    }

    /* ------------------------------------------------------------ 公共 */

    private void persist(Task task, Video video, Map<String, Object> content,
                         List<OutputItem> items, String modelName, String strategy) {
        support.clearPrevious(task.getId(), "PPT");

        Output output = new Output();
        output.setTaskId(task.getId());
        output.setVideoId(video.getId());
        output.setOutputType("PPT");
        output.setVersion(1);
        output.setStatus("DEGRADED");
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

    private Map<String, Object> slide(int page, String type, String title) {
        return slide(page, type, title, null);
    }

    private Map<String, Object> slide(int page, String type, String title, List<String> points) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("page", page);
        node.put("type", type);
        node.put("title", title);
        if (points != null && !points.isEmpty()) {
            node.put("points", points);
        }
        return node;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("PPT 大纲序列化失败", e);
        }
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
}
