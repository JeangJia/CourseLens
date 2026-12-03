package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("api_call_log")
public class ApiCallLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private String provider;

    private String model;

    private String modelVersion;

    /** ASR / SEGMENT / SUMMARY / EXTRACT / OUTLINE / VISION */
    private String purpose;

    private String requestParams;

    private Integer inputTokens;

    private Integer outputTokens;

    private Integer audioMs;

    private Integer durationMs;

    private Integer costCents;

    private String status;

    private LocalDateTime createdAt;
}
