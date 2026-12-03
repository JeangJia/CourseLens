package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jeang.courselendbackend.common.BizException;
import com.jeang.courselendbackend.common.PageResult;
import com.jeang.courselendbackend.common.ResultCode;
import com.jeang.courselendbackend.dto.TaskCreateRequest;
import com.jeang.courselendbackend.entity.CopyrightRecord;
import com.jeang.courselendbackend.entity.ApiCallLog;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.TaskStep;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.ApiCallLogMapper;
import com.jeang.courselendbackend.mapper.CopyrightRecordMapper;
import com.jeang.courselendbackend.mapper.TaskMapper;
import com.jeang.courselendbackend.mapper.TaskStepMapper;
import com.jeang.courselendbackend.mapper.VideoMapper;
import com.jeang.courselendbackend.vo.TaskDetailVO;
import com.jeang.courselendbackend.vo.TaskMetricsVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TaskService {

    /** 公共前置步骤 */
    private static final List<String> PRE_STEPS =
            List.of("PROBE", "EXTRACT_AUDIO", "TRANSCRIBE", "SEGMENT");

    /** 允许的产出类型 */
    public static final List<String> ALLOWED_OUTPUTS = List.of("SUMMARY", "CARDS", "PPT");

    private final TaskMapper taskMapper;
    private final TaskStepMapper taskStepMapper;
    private final VideoMapper videoMapper;
    private final CopyrightRecordMapper copyrightRecordMapper;
    private final ApiCallLogMapper apiCallLogMapper;

    @Transactional
    public TaskDetailVO create(TaskCreateRequest request, Long userId) {
        Video video = videoMapper.selectById(request.getVideoId());
        if (video == null) {
            throw new BizException(ResultCode.VIDEO_NOT_FOUND);
        }

        // 授权门禁：未登记授权不允许进入生成流程
        Long authorized = copyrightRecordMapper.selectCount(Wrappers.<CopyrightRecord>lambdaQuery()
                .eq(CopyrightRecord::getVideoId, video.getId()));
        if (authorized == null || authorized == 0) {
            throw new BizException(ResultCode.NO_AUTHORIZATION);
        }

        List<String> outputs = request.getOutputs().stream()
                .filter(ALLOWED_OUTPUTS::contains)
                .distinct()
                .toList();
        if (outputs.isEmpty()) {
            throw new BizException(ResultCode.NO_OUTPUT_SELECTED);
        }

        Task task = new Task();
        task.setVideoId(video.getId());
        task.setOutputs(String.join(",", outputs));
        task.setStrategy(normalizeStrategy(request.getStrategy()));
        task.setStatus("PENDING");
        task.setCostCents(0);
        task.setCreatedBy(userId);
        taskMapper.insert(task);

        List<String> steps = new ArrayList<>(PRE_STEPS);
        steps.addAll(outputs);
        for (String step : steps) {
            TaskStep taskStep = new TaskStep();
            taskStep.setTaskId(task.getId());
            taskStep.setStep(step);
            taskStep.setStatus("PENDING");
            taskStep.setAttempt(0);
            taskStepMapper.insert(taskStep);
        }

        return detail(task.getId());
    }

    public PageResult<Task> page(long current, long size, String status) {
        Page<Task> page = new Page<>(current, size);
        Page<Task> result = taskMapper.selectPage(page, Wrappers.<Task>lambdaQuery()
                .eq(StringUtils.hasText(status), Task::getStatus, status)
                .orderByDesc(Task::getId));
        return PageResult.of(result);
    }

    public TaskDetailVO detail(Long id) {
        Task task = taskMapper.selectById(id);
        if (task == null) {
            throw new BizException(ResultCode.TASK_NOT_FOUND);
        }
        TaskDetailVO vo = new TaskDetailVO();
        vo.setTask(task);
        vo.setVideo(videoMapper.selectById(task.getVideoId()));
        vo.setSteps(taskStepMapper.selectList(Wrappers.<TaskStep>lambdaQuery()
                .eq(TaskStep::getTaskId, id)
                .orderByAsc(TaskStep::getId)));
        return vo;
    }

    /**
     * 单步重试：只重置这一步，其他步骤与产出不受影响。
     */
    @Transactional
    public TaskDetailVO retryStep(Long taskId, String stepName) {
        Task task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BizException(ResultCode.TASK_NOT_FOUND);
        }
        TaskStep step = taskStepMapper.selectOne(Wrappers.<TaskStep>lambdaQuery()
                .eq(TaskStep::getTaskId, taskId)
                .eq(TaskStep::getStep, stepName));
        if (step == null) {
            throw new BizException(ResultCode.STEP_NOT_FOUND);
        }

        step.setStatus("PENDING");
        step.setAttempt(step.getAttempt() == null ? 1 : step.getAttempt() + 1);
        step.setErrorCode(null);
        step.setErrorMsg(null);
        step.setStartedAt(null);
        step.setFinishedAt(null);
        taskStepMapper.updateById(step);

        task.setStatus("PENDING");
        task.setCurrentStep(stepName);
        task.setFinishedAt(null);
        taskMapper.updateById(task);

        return detail(taskId);
    }

    @Transactional
    public TaskDetailVO cancel(Long taskId) {
        Task task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BizException(ResultCode.TASK_NOT_FOUND);
        }
        if (!List.of("PENDING", "RUNNING", "PARTIAL").contains(task.getStatus())) {
            throw new BizException(ResultCode.TASK_STATE_CONFLICT);
        }
        task.setStatus("CANCELED");
        taskMapper.updateById(task);
        return detail(taskId);
    }

    /**
     * 导入字幕后把该视频最近一个未完成的整单重跑（所有步骤回到 PENDING）。
     */    @Transactional
    public void requeueLatestForVideo(Long videoId) {
        requeueLatestForVideo(videoId, false);
    }

    /**
     * @param includeCompleted 为 true 时连已完成的任务也重置（改术语表后重新生成）
     */
    @Transactional
    public void requeueLatestForVideo(Long videoId, boolean includeCompleted) {
        List<String> statuses = includeCompleted
                ? List.of("PARTIAL", "FAILED", "CANCELED", "COMPLETED")
                : List.of("PARTIAL", "FAILED", "CANCELED");

        List<Task> tasks = taskMapper.selectList(Wrappers.<Task>lambdaQuery()
                .eq(Task::getVideoId, videoId)
                .in(Task::getStatus, statuses)
                .orderByDesc(Task::getId)
                .last("limit 1"));
        if (tasks.isEmpty()) {
            return;
        }
        Task task = tasks.get(0);
        List<TaskStep> steps = taskStepMapper.selectList(Wrappers.<TaskStep>lambdaQuery()
                .eq(TaskStep::getTaskId, task.getId()));
        for (TaskStep step : steps) {
            step.setStatus("PENDING");
            step.setErrorCode(null);
            step.setErrorMsg(null);
            step.setStartedAt(null);
            step.setFinishedAt(null);
            taskStepMapper.updateById(step);
        }
        task.setStatus("PENDING");
        task.setCurrentStep(null);
        task.setFinishedAt(null);
        taskMapper.updateById(task);
    }

    /**
     * 单任务调用指标：调用次数、token、耗时、成本。
     */
    public TaskMetricsVO metrics(Long taskId) {
        Task task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new BizException(ResultCode.TASK_NOT_FOUND);
        }

        List<ApiCallLog> logs = apiCallLogMapper.selectList(Wrappers.<ApiCallLog>lambdaQuery()
                .eq(ApiCallLog::getTaskId, taskId));

        long tokensIn = 0;
        long tokensOut = 0;
        int callMillis = 0;
        int costCents = 0;
        for (ApiCallLog log : logs) {
            if (log.getInputTokens() != null) {
                tokensIn += log.getInputTokens();
            }
            if (log.getOutputTokens() != null) {
                tokensOut += log.getOutputTokens();
            }
            if (log.getDurationMs() != null) {
                callMillis += log.getDurationMs();
            }
            if (log.getCostCents() != null) {
                costCents += log.getCostCents();
            }
        }

        TaskMetricsVO vo = new TaskMetricsVO();
        vo.setTaskId(taskId);
        vo.setStrategy(task.getStrategy());
        vo.setStatus(task.getStatus());
        vo.setLlmCalls(logs.size());
        vo.setTokensIn(tokensIn);
        vo.setTokensOut(tokensOut);
        vo.setCallMillis(callMillis);
        vo.setCostCents(costCents);

        if (task.getStartedAt() != null) {
            vo.setStartedAt(task.getStartedAt().toString());
        }
        if (task.getFinishedAt() != null) {
            vo.setFinishedAt(task.getFinishedAt().toString());
        }
        if (task.getStartedAt() != null && task.getFinishedAt() != null) {
            vo.setWallMillis(Duration.between(task.getStartedAt(), task.getFinishedAt()).toMillis());
        }
        return vo;
    }

    private String normalizeStrategy(String strategy) {
        if (strategy == null) {
            return "auto";
        }
        String normalized = strategy.trim().toLowerCase();
        return List.of("rule", "llm").contains(normalized) ? normalized : "auto";
    }
}
