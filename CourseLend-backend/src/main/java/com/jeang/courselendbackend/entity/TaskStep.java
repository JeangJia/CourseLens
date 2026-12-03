package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("task_step")
public class TaskStep {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    /** PROBE/EXTRACT_AUDIO/TRANSCRIBE/SEGMENT/SUMMARY/CARDS/PPT */
    private String step;

    /** PENDING / RUNNING / OK / DEGRADED / FAILED */
    private String status;

    private Integer attempt;

    private String outputRef;

    private String errorCode;

    private String errorMsg;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;
}
