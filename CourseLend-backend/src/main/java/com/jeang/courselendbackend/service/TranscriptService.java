package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.dto.ai.AiTranscribeResult;
import com.jeang.courselendbackend.entity.TranscriptSentence;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.TranscriptSentenceMapper;
import com.jeang.courselendbackend.mapper.VideoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 逐字稿：支持导入 srt / vtt / txt，作为转写不可用时的降级通道。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TranscriptService {

    private static final Pattern TIME_LINE = Pattern.compile(
            "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*"
                    + "(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{3})");

    private static final Pattern TAG = Pattern.compile("<[^>]+>|\\{[^}]+}");

    private final TranscriptSentenceMapper transcriptSentenceMapper;
    private final VideoMapper videoMapper;

    public List<TranscriptSentence> list(Long videoId) {
        return transcriptSentenceMapper.selectList(Wrappers.<TranscriptSentence>lambdaQuery()
                .eq(TranscriptSentence::getVideoId, videoId)
                .orderByAsc(TranscriptSentence::getSeq));
    }

    public boolean hasTranscript(Long videoId) {
        Long count = transcriptSentenceMapper.selectCount(Wrappers.<TranscriptSentence>lambdaQuery()
                .eq(TranscriptSentence::getVideoId, videoId));
        return count != null && count > 0;
    }

    /**
     * 清空逐字稿（改术语表后重新转写时用）。
     */
    @Transactional
    public void clear(Long videoId) {
        transcriptSentenceMapper.delete(Wrappers.<TranscriptSentence>lambdaQuery()
                .eq(TranscriptSentence::getVideoId, videoId));
    }

    @Transactional
    public int importSubtitles(Long videoId, MultipartFile file) {
        Video video = videoMapper.selectById(videoId);
        if (video == null) {
            throw new BizException(ResultCode.VIDEO_NOT_FOUND);
        }
        if (file == null || file.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "字幕文件为空");
        }

        String content;
        try {
            content = new String(file.getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "字幕文件读取失败");
        }
        content = content.replace("\r\n", "\n").replace('\r', '\n');

        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        List<TranscriptSentence> sentences = name.endsWith(".txt")
                ? parsePlain(content, video.getDurationMs())
                : parseSubtitle(content);

        if (sentences.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "未能从文件中解析出字幕内容");
        }

        transcriptSentenceMapper.delete(Wrappers.<TranscriptSentence>lambdaQuery()
                .eq(TranscriptSentence::getVideoId, videoId));

        int seq = 1;
        for (TranscriptSentence s : sentences) {
            s.setId(null);
            s.setVideoId(videoId);
            s.setSeq(seq++);
            transcriptSentenceMapper.insert(s);
        }
        log.info("导入字幕 videoId={}, sentences={}", videoId, sentences.size());
        return sentences.size();
    }

    /**
     * 保存本地转写结果，覆盖该视频原有逐字稿。
     */
    @Transactional
    public int saveSegments(Long videoId, List<AiTranscribeResult.Segment> segments) {
        transcriptSentenceMapper.delete(Wrappers.<TranscriptSentence>lambdaQuery()
                .eq(TranscriptSentence::getVideoId, videoId));

        int seq = 1;
        for (AiTranscribeResult.Segment segment : segments) {
            if (segment.text() == null || segment.text().isBlank()) {
                continue;
            }
            TranscriptSentence entity = new TranscriptSentence();
            entity.setVideoId(videoId);
            entity.setSeq(seq++);
            entity.setStartMs(Math.max(0, segment.startMs()));
            entity.setEndMs(Math.max(segment.endMs(), segment.startMs() + 300));
            entity.setText(segment.text().trim());
            transcriptSentenceMapper.insert(entity);
        }
        return seq - 1;
    }

    private List<TranscriptSentence> parseSubtitle(String content) {
        List<TranscriptSentence> result = new ArrayList<>();
        String[] lines = content.split("\n");

        int i = 0;
        while (i < lines.length) {
            Matcher m = TIME_LINE.matcher(lines[i]);
            if (!m.find()) {
                i++;
                continue;
            }
            int startMs = toMs(m, 1);
            int endMs = toMs(m, 5);
            i++;

            StringBuilder text = new StringBuilder();
            while (i < lines.length && !lines[i].isBlank() && !TIME_LINE.matcher(lines[i]).find()) {
                String cleaned = TAG.matcher(lines[i]).replaceAll("").trim();
                if (!cleaned.isEmpty()) {
                    text.append(cleaned).append(' ');
                }
                i++;
            }
            if (!text.isEmpty()) {
                TranscriptSentence s = new TranscriptSentence();
                s.setStartMs(startMs);
                s.setEndMs(Math.max(endMs, startMs + 500));
                s.setText(text.toString().trim());
                result.add(s);
            }
        }
        return result;
    }

    /**
     * 纯文本没有时间轴，按字数比例把句子铺满视频时长，保证还能按时间跳转。
     */
    private List<TranscriptSentence> parsePlain(String content, Integer durationMs) {
        String[] parts = content.split("(?<=[。！？!?])|\\n");
        List<String> texts = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.length() >= 4) {
                texts.add(trimmed);
            }
        }
        if (texts.isEmpty()) {
            return List.of();
        }

        int totalChars = texts.stream().mapToInt(String::length).sum();
        int totalMs = (durationMs == null || durationMs <= 0) ? totalChars * 200 : durationMs;

        List<TranscriptSentence> result = new ArrayList<>();
        int cursor = 0;
        for (String text : texts) {
            int span = Math.max(800, (int) Math.round((double) text.length() / totalChars * totalMs));
            TranscriptSentence s = new TranscriptSentence();
            s.setStartMs(cursor);
            s.setEndMs(cursor + span);
            s.setText(text);
            result.add(s);
            cursor += span;
        }
        return result;
    }

    private int toMs(Matcher m, int offset) {
        int hours = Integer.parseInt(m.group(offset));
        int minutes = Integer.parseInt(m.group(offset + 1));
        int seconds = Integer.parseInt(m.group(offset + 2));
        int millis = Integer.parseInt(m.group(offset + 3));
        return ((hours * 3600 + minutes * 60 + seconds) * 1000) + millis;
    }
}
