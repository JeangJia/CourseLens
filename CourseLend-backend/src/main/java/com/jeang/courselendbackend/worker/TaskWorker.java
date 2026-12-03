package com.jeang.courselendbackend.worker;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.common.StepSkippedException;
import com.jeang.courselendbackend.dto.ai.AiTranscribeResult;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.TaskStep;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.TaskMapper;
import com.jeang.courselendbackend.mapper.TaskStepMapper;
import com.jeang.courselendbackend.mapper.VideoMapper;
import com.jeang.courselendbackend.service.ExtractService;
import com.jeang.courselendbackend.service.MediaPipelineService;
import com.jeang.courselendbackend.service.PptOutlineService;
import com.jeang.courselendbackend.service.PptRenderService;
import com.jeang.courselendbackend.service.SegmentService;
import com.jeang.courselendbackend.service.SummaryService;
import com.jeang.courselendbackend.service.TranscriptService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 任务执行器（单实例串行消费）。
 *
 * 步骤异常分两类：
 *  - StepSkippedException：预期内的跳过（无本地文件、无逐字稿、渲染未接入），记 DEGRADED 继续
 *  - 其他异常：真正的错误，记 FAILED 并终止
 *
 * 任一步骤 DEGRADED，任务终态为 PARTIAL；全部 OK 才是 COMPLETED。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TaskWorker {

    private static final int BATCH_SIZE = 3;

    private final TaskMapper taskMapper;
    private final TaskStepMapper taskStepMapper;
    private final VideoMapper videoMapper;
    private final MediaPipelineService mediaPipelineService;
    private final TranscriptService transcriptService;
    private final SegmentService segmentService;
    private final SummaryService summaryService;
    private final ExtractService extractService;
    private final PptOutlineService pptOutlineService;
    private final PptRenderService pptRenderService;

    private final AtomicBoolean running = new AtomicBoolean(false);

    @Scheduled(fixedDelay = 3000, initialDelay = 5000)
    public void tick() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            runOnce();
        } catch (Exception e) {
            log.error("任务轮询异常", e);
        } finally {
            running.set(false);
        }
    }

    private void runOnce() {
        List<Task> pending = taskMapper.selectList(Wrappers.<Task>lambdaQuery()
                .eq(Task::getStatus, "PENDING")
                .orderByAsc(Task::getId)
                .last("limit " + BATCH_SIZE));

        for (Task task : pending) {
            if (!claim(task.getId())) {
                continue;
            }
            task.setStatus("RUNNING");
            execute(task);
        }
    }

    /**
     * 乐观抢占：只有 status 仍是 PENDING 时才置为 RUNNING，避免重复消费。
     */
    private boolean claim(Long taskId) {
        int rows = taskMapper.update(null, Wrappers.<Task>lambdaUpdate()
                .eq(Task::getId, taskId)
                .eq(Task::getStatus, "PENDING")
                .set(Task::getStatus, "RUNNING")
                .set(Task::getStartedAt, LocalDateTime.now()));
        return rows > 0;
    }

    private void execute(Task task) {
        Video video = videoMapper.selectById(task.getVideoId());
        if (video == null) {
            finish(task, "FAILED", null);
            return;
        }

        List<TaskStep> steps = taskStepMapper.selectList(Wrappers.<TaskStep>lambdaQuery()
                .eq(TaskStep::getTaskId, task.getId())
                .orderByAsc(TaskStep::getId));

        boolean degraded = false;

        for (TaskStep step : steps) {
            // 断点续跑：已完成的步骤直接跳过
            if (!"PENDING".equals(step.getStatus())) {
                continue;
            }
            markRunning(task, step);
            try {
                runStep(task, step, video);
                markOk(step);
            } catch (StepSkippedException e) {
                log.info("任务 {} 步骤 {} 降级: {}", task.getId(), step.getStep(), e.getMessage());
                markDegraded(step, e.getMessage());
                degraded = true;
            } catch (Exception e) {
                log.warn("任务 {} 步骤 {} 失败: {}", task.getId(), step.getStep(), e.getMessage());
                failStep(task, step, e.getMessage());
                return;
            }
        }

        finish(task, degraded ? "PARTIAL" : "COMPLETED", null);
    }

    private void runStep(Task task, TaskStep step, Video video) {
        switch (step.getStep()) {
            case "PROBE" -> probe(video);
            case "EXTRACT_AUDIO" -> extractAudio(video);
            case "TRANSCRIBE" -> checkTranscript(video);
            case "SEGMENT" -> segmentService.segment(video);
            case "SUMMARY" -> summaryService.generate(task, video);
            case "CARDS" -> extractService.generate(task, video);
            case "PPT" -> {
                pptOutlineService.generate(task, video);
                if (!pptRenderService.render(task, video)) {
                    throw new StepSkippedException("pptx 渲染未完成，仅保留大纲");
                }
            }
            default -> throw new StepSkippedException("未知步骤：" + step.getStep());
        }
    }

    private void probe(Video video) {
        if (!StringUtils.hasText(video.getFilePath())) {
            throw new StepSkippedException("链接登记的视频没有本地文件，跳过元信息探测");
        }
        try {
            mediaPipelineService.probeAndUpdate(video);
        } catch (Exception e) {
            throw new StepSkippedException("元信息探测未完成：" + e.getMessage());
        }
    }

    private void extractAudio(Video video) {
        if (!StringUtils.hasText(video.getFilePath())) {
            throw new StepSkippedException("链接登记的视频没有本地文件，跳过音轨抽取");
        }
        try {
            mediaPipelineService.extractAudio(video);
        } catch (Exception e) {
            throw new StepSkippedException("音轨抽取未完成：" + e.getMessage());
        }
    }

    /**
     * 转写步骤：已有逐字稿（ASR 或导入字幕）就直接通过，否则调用本地 whisper。
     */
    private void checkTranscript(Video video) {
        if (transcriptService.hasTranscript(video.getId())) {
            return;
        }
        if (!StringUtils.hasText(video.getAudioPath())) {
            throw new StepSkippedException("没有可用音轨：请上传视频文件，或导入 srt/vtt/txt 字幕");
        }

        AiTranscribeResult result;
        try {
            result = mediaPipelineService.transcribe(video);
        } catch (Exception e) {
            throw new StepSkippedException("本地转写失败：" + e.getMessage());
        }
        if (result == null || result.segments() == null || result.segments().isEmpty()) {
            throw new StepSkippedException("转写结果为空（音频中可能没有人声）");
        }

        int saved = transcriptService.saveSegments(video.getId(), result.segments());
        log.info("本地转写完成 videoId={}, model={}, segments={}",
                video.getId(), result.model(), saved);
    }

    private void markRunning(Task task, TaskStep step) {
        step.setStatus("RUNNING");
        step.setStartedAt(LocalDateTime.now());
        step.setAttempt(step.getAttempt() == null ? 1 : step.getAttempt() + 1);
        taskStepMapper.updateById(step);

        task.setCurrentStep(step.getStep());
        taskMapper.updateById(task);
    }

    private void markOk(TaskStep step) {
        step.setStatus("OK");
        step.setErrorCode(null);
        step.setErrorMsg(null);
        step.setFinishedAt(LocalDateTime.now());
        taskStepMapper.updateById(step);
    }

    private void markDegraded(TaskStep step, String message) {
        step.setStatus("DEGRADED");
        step.setErrorCode("STEP_DEGRADED");
        step.setErrorMsg(trim(message));
        step.setFinishedAt(LocalDateTime.now());
        taskStepMapper.updateById(step);
    }

    private void failStep(Task task, TaskStep step, String message) {
        step.setStatus("FAILED");
        step.setErrorCode("STEP_FAILED");
        step.setErrorMsg(trim(message));
        step.setFinishedAt(LocalDateTime.now());
        taskStepMapper.updateById(step);

        finish(task, "FAILED", step.getStep());
    }

    private void finish(Task task, String status, String currentStep) {
        task.setStatus(status);
        if (currentStep != null) {
            task.setCurrentStep(currentStep);
        }
        task.setFinishedAt(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    private String trim(String message) {
        if (message == null) {
            return null;
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
