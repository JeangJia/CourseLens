package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("task")
public class Task {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long videoId;

    /** SUMMARY,CARDS,PPT */
    private String outputs;

    /** auto / rule / llm —— 对照实验用 */
    private String strategy;

    /** PENDING / RUNNING / COMPLETED / PARTIAL / FAILED / CANCELED */
    private String status;

    private String currentStep;

    private Integer costCents;

    private LocalDateTime startedAt;

    private LocalDateTime finishedAt;

    private Long createdBy;

    private LocalDateTime createdAt;
}
