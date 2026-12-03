package com.jeang.courselendbackend.vo;

import lombok.Data;

/**
 * 单个任务的调用指标，对照实验与成本核算用。
 */
@Data
public class TaskMetricsVO {

    private Long taskId;
    private String strategy;
    private String status;

    private int llmCalls;
    private long tokensIn;
    private long tokensOut;
    private int callMillis;
    private int costCents;

    private String startedAt;
    private String finishedAt;
    private long wallMillis;
}
