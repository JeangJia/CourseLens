package com.jeang.courselendbackend.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

@Data
public class TaskCreateRequest {

    @NotNull(message = "请选择视频")
    private Long videoId;

    @NotEmpty(message = "至少选择一种产出类型")
    private List<String> outputs;

    /** auto（默认，LLM 优先失败回退）/ rule（只用规则基线）/ llm（只走模型，失败即降级） */
    private String strategy = "auto";
}
