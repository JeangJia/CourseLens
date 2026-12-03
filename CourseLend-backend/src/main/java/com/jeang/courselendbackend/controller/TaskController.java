package com.jeang.courselendbackend.controller;

import com.jeang.courselendbackend.common.PageResult;
import com.jeang.courselendbackend.common.Result;
import com.jeang.courselendbackend.dto.TaskCreateRequest;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.security.UserContext;
import com.jeang.courselendbackend.service.TaskService;
import com.jeang.courselendbackend.vo.TaskDetailVO;
import com.jeang.courselendbackend.vo.TaskMetricsVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tasks")
@RequiredArgsConstructor
public class TaskController {

    private final TaskService taskService;

    @PostMapping
    public Result<TaskDetailVO> create(@Valid @RequestBody TaskCreateRequest request) {
        return Result.ok(taskService.create(request, UserContext.currentUserId()));
    }

    @GetMapping
    public Result<PageResult<Task>> page(@RequestParam(defaultValue = "1") long current,
                                         @RequestParam(defaultValue = "10") long size,
                                         @RequestParam(required = false) String status) {
        return Result.ok(taskService.page(current, size, status));
    }

    @GetMapping("/{id}")
    public Result<TaskDetailVO> detail(@PathVariable Long id) {
        return Result.ok(taskService.detail(id));
    }

    @PostMapping("/{id}/steps/{step}/retry")
    public Result<TaskDetailVO> retry(@PathVariable Long id, @PathVariable String step) {
        return Result.ok(taskService.retryStep(id, step));
    }

    @PostMapping("/{id}/cancel")
    public Result<TaskDetailVO> cancel(@PathVariable Long id) {
        return Result.ok(taskService.cancel(id));
    }

    @GetMapping("/{id}/metrics")
    public Result<TaskMetricsVO> metrics(@PathVariable Long id) {
        return Result.ok(taskService.metrics(id));
    }
}
