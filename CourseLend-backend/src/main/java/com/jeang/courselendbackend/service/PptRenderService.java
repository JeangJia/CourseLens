package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.client.AiServiceClient;
import com.jeang.courselendbackend.config.CourseLendProperties;
import com.jeang.courselendbackend.dto.ai.AiRenderResult;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.OutputMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 把 PPT 大纲交给 Python 侧渲染成 .pptx，并把文件路径回写到产出表。
 *
 * 渲染失败不抛异常，只返回 false——调用方据此把步骤记为 DEGRADED，
 * 大纲仍然保留，符合"渲染失败降级为大纲"的验收口径。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PptRenderService {

    private final AiServiceClient aiServiceClient;
    private final OutputMapper outputMapper;
    private final CourseLendProperties properties;

    public boolean render(Task task, Video video) {
        Output output = outputMapper.selectOne(Wrappers.<Output>lambdaQuery()
                .eq(Output::getTaskId, task.getId())
                .eq(Output::getOutputType, "PPT")
                .orderByDesc(Output::getId)
                .last("limit 1"));

        if (output == null || !StringUtils.hasText(output.getContent())) {
            log.warn("没有可渲染的 PPT 大纲 taskId={}", task.getId());
            return false;
        }

        Path outDir = Paths.get(properties.getAi().getWorkDir(),
                String.valueOf(video.getId())).toAbsolutePath().normalize();

        AiRenderResult result;
        try {
            String template = "campus-blue";
            result = aiServiceClient.renderPptx(output.getContent(), outDir.toString(), template);
        } catch (Exception e) {
            log.warn("pptx 渲染失败 taskId={}: {}", task.getId(), e.getMessage());
            return false;
        }

        if (result == null || !StringUtils.hasText(result.pptxPath())) {
            return false;
        }

        output.setFilePath(result.pptxPath());
        output.setStatus("OK");
        outputMapper.updateById(output);

        log.info("pptx 渲染完成 taskId={}, pages={}, overflowRate={}",
                task.getId(), result.pageCount(), result.overflowRate());
        return true;
    }
}
