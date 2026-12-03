package com.jeang.courselendbackend.service;

import com.jeang.courselendbackend.client.AiServiceClient;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.dto.ai.AiExtractResult;
import com.jeang.courselendbackend.dto.ai.AiProbeResult;
import com.jeang.courselendbackend.dto.ai.AiTranscribeResult;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.VideoMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 媒体链路：所有与 Python 服务交互的地方都收敛在这里，
 * 便于以后替换实现而不动业务代码。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MediaPipelineService {

    private final AiServiceClient aiServiceClient;
    private final VideoMapper videoMapper;
    private final CourseLendProperties properties;

    /**
     * 探测元信息并回写视频档案；没有音轨的视频标记为 INVALID。
     */
    public Video probeAndUpdate(Video video) {
        Path file = resolveVideoFile(video);

        AiProbeResult result;
        try {
            result = aiServiceClient.probe(file.toString());
        } catch (RestClientException e) {
            throw new BizException(ResultCode.AI_SERVICE_UNAVAILABLE, brief(e));
        }
        if (result == null) {
            throw new BizException(ResultCode.AI_CALL_FAILED, "探测结果为空");
        }

        video.setDurationMs((int) Math.min(result.durationMs(), Integer.MAX_VALUE));
        video.setFormat(result.format());
        video.setHasAudio(result.hasAudio());
        if (result.sizeBytes() != null) {
            video.setSizeBytes(result.sizeBytes());
        }
        video.setStatus(result.hasAudio() ? "READY" : "INVALID");
        videoMapper.updateById(video);

        log.info("探测完成 videoId={}, duration={}ms, hasAudio={}, format={}",
                video.getId(), video.getDurationMs(), video.getHasAudio(), video.getFormat());
        return video;
    }

    /**
     * 抽取 16k 单声道音轨，产物落在 {workDir}/{videoId}/audio.wav。
     */
    public AiExtractResult extractAudio(Video video) {
        Path file = resolveVideoFile(video);
        Path outDir = Paths.get(properties.getAi().getWorkDir(),
                String.valueOf(video.getId())).toAbsolutePath().normalize();

        AiExtractResult result;
        try {
            result = aiServiceClient.extractAudio(file.toString(), outDir.toString(), true);
        } catch (RestClientException e) {
            throw new BizException(ResultCode.AI_SERVICE_UNAVAILABLE, brief(e));
        }
        if (result == null || !StringUtils.hasText(result.audioPath())) {
            throw new BizException(ResultCode.AI_CALL_FAILED, "音轨抽取结果为空");
        }

        video.setAudioPath(result.audioPath());
        videoMapper.updateById(video);
        log.info("音轨抽取完成 videoId={}, audio={}, segments={}",
                video.getId(), result.audioPath(),
                result.segments() == null ? 0 : result.segments().size());
        return result;
    }

    /**
     * 调用本地 whisper 转写音轨。
     *
     * 把视频标题作为术语偏置提示词——实测能显著减少"导数→岛树"这类同音误识。
     */
    public AiTranscribeResult transcribe(Video video) {
        if (!StringUtils.hasText(video.getAudioPath())) {
            throw new BizException(ResultCode.VIDEO_INVALID, "该视频没有已抽取的音轨");
        }

        String prompt = buildAsrPrompt(video);

        try {
            return aiServiceClient.transcribe(video.getAudioPath(), prompt);
        } catch (RestClientException e) {
            throw new BizException(ResultCode.AI_SERVICE_UNAVAILABLE, brief(e));
        }
    }

    /**
     * ASR 提示词：术语表优先级最高，其次是视频标题。
     * 实测同一段音频，"驻点"在给出术语后能正确识别，否则会变成"柱点"。
     */
    private String buildAsrPrompt(Video video) {
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(video.getGlossary())) {
            parts.add("本课程的专业术语包括：" + video.getGlossary() + "。请按术语原样转写。");
        }
        if (StringUtils.hasText(video.getTitle())) {
            parts.add("本视频标题：" + video.getTitle() + "。");
        }
        return parts.isEmpty() ? null : String.join("\n", parts);
    }

    private Path resolveVideoFile(Video video) {
        if (!StringUtils.hasText(video.getFilePath())) {
            throw new BizException(ResultCode.VIDEO_INVALID, "链接登记的视频没有本地文件，无法处理");
        }
        return Paths.get(properties.getUploadDir(), video.getFilePath())
                .toAbsolutePath().normalize();
    }

    private String brief(Exception e) {
        String msg = e.getMessage();
        return "AI 服务不可用：" + (msg == null ? e.getClass().getSimpleName()
                : msg.length() > 200 ? msg.substring(0, 200) : msg);
    }
}
