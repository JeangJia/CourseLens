package com.jeang.courselendbackend.vo;

import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.TaskStep;
import com.jeang.courselendbackend.entity.Video;
import lombok.Data;

import java.util.List;

@Data
public class TaskDetailVO {

    private Task task;

    private Video video;

    private List<TaskStep> steps;
}
