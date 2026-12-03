package com.jeang.courselendbackend.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AuthorizationRequest {

    @NotBlank(message = "请选择授权类型")
    private String licenseType;

    private String licenseNote;

    private String evidencePath;
}
