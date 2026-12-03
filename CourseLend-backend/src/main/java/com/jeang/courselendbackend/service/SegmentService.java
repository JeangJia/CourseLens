package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.common.StepSkippedException;
import com.jeang.courselendbackend.entity.KnowledgePoint;
import com.jeang.courselendbackend.entity.TranscriptSentence;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.KnowledgePointMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 知识点切分（规则版基线）。
 *
 * 双条件："语义边界 + 时长"——句间停顿超过阈值，或跨度超过上限就断开。
 * 这是 PQ1 的基线实现；接入 LLM 后可以替换成模型判定，接口保持不变。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SegmentService {

    /** 章节：停顿超过 8 秒，或单章超过 5 分钟 */
    private static final int CHAPTER_GAP_MS = 8_000;
    private static final int CHAPTER_MAX_MS = 5 * 60_000;

    /** 知识点：停顿超过 3 秒，或单点超过 90 秒 */
    private static final int KP_GAP_MS = 3_000;
    private static final int KP_MAX_MS = 90_000;

    private static final int TITLE_MAX = 20;

    private final TranscriptService transcriptService;
    private final KnowledgePointMapper knowledgePointMapper;

    @Transactional
    public int segment(Video video) {
        List<TranscriptSentence> sentences = transcriptService.list(video.getId());
        if (sentences.isEmpty()) {
            throw new StepSkippedException("缺少逐字稿，无法切分知识点");
        }

        knowledgePointMapper.delete(Wrappers.<KnowledgePoint>lambdaQuery()
                .eq(KnowledgePoint::getVideoId, video.getId()));

        List<List<TranscriptSentence>> chapters = split(sentences, CHAPTER_GAP_MS, CHAPTER_MAX_MS);

        int order = 1;
        int kpCount = 0;
        for (int ci = 0; ci < chapters.size(); ci++) {
            List<TranscriptSentence> chapterGroup = chapters.get(ci);

            KnowledgePoint chapter = new KnowledgePoint();
            chapter.setVideoId(video.getId());
            chapter.setCode(String.valueOf(ci + 1));
            chapter.setLevel(1);
            chapter.setTitle(title(chapterGroup.get(0).getText()));
            chapter.setSummary(joinText(chapterGroup));
            chapter.setStartMs(chapterGroup.get(0).getStartMs());
            chapter.setEndMs(chapterGroup.get(chapterGroup.size() - 1).getEndMs());
            chapter.setOrderNo(order++);
            chapter.setConfidence(new BigDecimal("0.65"));
            knowledgePointMapper.insert(chapter);

            List<List<TranscriptSentence>> points = split(chapterGroup, KP_GAP_MS, KP_MAX_MS);
            // 章节内只有一个知识点时不再建子节点，避免父子同名
            if (points.size() <= 1) {
                continue;
            }
            // 首段往往是章节导语，和章节标题重合，跳过以免出现同名子点
            if (points.get(0).size() == 1) {
                points = points.subList(1, points.size());
            }
            if (points.isEmpty()) {
                continue;
            }
            int k = 1;
            for (List<TranscriptSentence> pointGroup : points) {
                KnowledgePoint kp = new KnowledgePoint();
                kp.setVideoId(video.getId());
                kp.setParentId(chapter.getId());
                kp.setCode((ci + 1) + "." + k);
                kp.setLevel(2);
                kp.setTitle(pointTitle(pointGroup, chapter.getTitle()));
                kp.setStartMs(pointGroup.get(0).getStartMs());
                kp.setEndMs(pointGroup.get(pointGroup.size() - 1).getEndMs());
                kp.setOrderNo(order++);
                kp.setConfidence(new BigDecimal("0.60"));
                knowledgePointMapper.insert(kp);
                kpCount++;
                k++;
            }
        }

        log.info("知识点切分完成 videoId={}, chapters={}, points={}",
                video.getId(), chapters.size(), kpCount);
        return chapters.size() + kpCount;
    }

    private List<List<TranscriptSentence>> split(List<TranscriptSentence> sentences, int gapMs, int maxSpanMs) {
        List<List<TranscriptSentence>> groups = new ArrayList<>();
        List<TranscriptSentence> current = new ArrayList<>();

        for (TranscriptSentence s : sentences) {
            if (current.isEmpty()) {
                current.add(s);
                continue;
            }
            TranscriptSentence prev = current.get(current.size() - 1);
            int gap = s.getStartMs() - prev.getEndMs();
            int span = s.getEndMs() - current.get(0).getStartMs();
            if (gap > gapMs || span > maxSpanMs) {
                groups.add(current);
                current = new ArrayList<>();
            }
            current.add(s);
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    /**
     * 子点标题取组内信息量最大的句子，避开与章节标题重复。
     */
    private String pointTitle(List<TranscriptSentence> group, String chapterTitle) {
        List<TranscriptSentence> sorted = group.stream()
                .sorted((a, b) -> Integer.compare(len(b), len(a)))
                .toList();
        for (TranscriptSentence s : sorted) {
            String candidate = title(s.getText());
            if (!candidate.equals(chapterTitle)) {
                return candidate;
            }
        }
        return title(group.get(0).getText());
    }

    private int len(TranscriptSentence s) {
        return s.getText() == null ? 0 : s.getText().length();
    }

    private String title(String text) {        String cleaned = text.replaceAll("[，。！？、；：,.!?;:\\s]+", " ").trim();
        if (cleaned.length() <= TITLE_MAX) {
            return cleaned;
        }
        return cleaned.substring(0, TITLE_MAX) + "…";
    }

    private String joinText(List<TranscriptSentence> group) {
        StringBuilder sb = new StringBuilder();
        for (TranscriptSentence s : group) {
            sb.append(s.getText());
        }
        String text = sb.toString();
        return text.length() > 120 ? text.substring(0, 120) + "…" : text;
    }
}
