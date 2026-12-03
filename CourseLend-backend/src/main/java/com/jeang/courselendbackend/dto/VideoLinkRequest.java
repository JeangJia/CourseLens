package com.jeang.courselendbackend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 链接登记：只记录来源与授权，不解析视频流。
 */
@Data
public class VideoLinkRequest {

    @NotBlank(message = "标题不能为空")
    private String title;

    @NotBlank(message = "来源地址不能为空")
    private String sourceUrl;

    private Integer durationMs;

    @NotBlank(message = "请选择授权类型")
    private String licenseType;

    private String licenseNote;
}
