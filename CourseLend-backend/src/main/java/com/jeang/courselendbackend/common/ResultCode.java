package com.jeang.courselendbackend.common;

import lombok.Getter;

/**
 * 统一错误码。前端约定 code == 0 为成功。
 */
@Getter
public enum ResultCode {

    SUCCESS(0, "success"),

    BAD_REQUEST(400, "请求参数不合法"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "没有操作权限"),
    NOT_FOUND(404, "资源不存在"),
    INTERNAL_ERROR(500, "服务器内部错误"),

    // 业务：1xxx 视频与授权
    VIDEO_NOT_FOUND(1001, "视频不存在"),
    NO_AUTHORIZATION(1002, "该视频未登记授权，不能进入生成流程"),
    VIDEO_INVALID(1003, "视频文件不合法或缺少音轨"),
    FILE_UPLOAD_FAILED(1004, "文件上传失败"),

    // 业务：2xxx 任务
    TASK_NOT_FOUND(2001, "任务不存在"),
    STEP_NOT_FOUND(2002, "任务步骤不存在"),
    TASK_STATE_CONFLICT(2003, "当前任务状态不允许该操作"),
    NO_OUTPUT_SELECTED(2004, "至少选择一种产出类型"),

    // 业务：3xxx AI 服务
    AI_SERVICE_UNAVAILABLE(3001, "AI 服务不可用"),
    AI_CALL_FAILED(3002, "AI 调用失败");

    private final int code;
    private final String msg;

    ResultCode(int code, String msg) {
        this.code = code;
        this.msg = msg;
    }
}
