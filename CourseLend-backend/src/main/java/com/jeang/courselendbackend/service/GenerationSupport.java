package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.OutputItem;
import com.jeang.courselendbackend.entity.TranscriptSentence;
import com.jeang.courselendbackend.mapper.OutputItemMapper;
import com.jeang.courselendbackend.mapper.OutputMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 生成类服务的公共动作：清理旧产出、按时间范围挑句子。
 *
 * 现在挑句子是规则式的；接入 LLM 后这里会被换成模型返回的引用句，
 * 但"每条内容必须绑定原文句"的约束不变。
 */
@Component
@RequiredArgsConstructor
public class GenerationSupport {

    private final OutputMapper outputMapper;
    private final OutputItemMapper outputItemMapper;

    public void clearPrevious(Long taskId, String outputType) {
        List<Output> olds = outputMapper.selectList(Wrappers.<Output>lambdaQuery()
                .eq(Output::getTaskId, taskId)
                .eq(Output::getOutputType, outputType));
        for (Output old : olds) {
            outputItemMapper.delete(Wrappers.<OutputItem>lambdaQuery()
                    .eq(OutputItem::getOutputId, old.getId()));
            outputMapper.deleteById(old.getId());
        }
    }

    public List<TranscriptSentence> inRange(List<TranscriptSentence> all, int startMs, int endMs) {
        return all.stream()
                .filter(s -> s.getEndMs() > startMs && s.getStartMs() < endMs)
                .toList();
    }

    /**
     * 取区间内信息量最大的句子（按字数近似），找不到就取时间上最近的一句。
     */
    public TranscriptSentence bestSentence(List<TranscriptSentence> all, int startMs, int endMs) {
        TranscriptSentence best = null;
        for (TranscriptSentence s : all) {
            if (s.getEndMs() <= startMs || s.getStartMs() >= endMs) {
                continue;
            }
            if (best == null || length(s) > length(best)) {
                best = s;
            }
        }
        if (best != null) {
            return best;
        }
        TranscriptSentence nearest = null;
        int minDistance = Integer.MAX_VALUE;
        for (TranscriptSentence s : all) {
            int distance = Math.abs(s.getStartMs() - startMs);
            if (distance < minDistance) {
                minDistance = distance;
                nearest = s;
            }
        }
        return nearest;
    }

    private int length(TranscriptSentence s) {
        return s.getText() == null ? 0 : s.getText().length();
    }
}
