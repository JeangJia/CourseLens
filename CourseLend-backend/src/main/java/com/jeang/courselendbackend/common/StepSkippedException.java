package com.jeang.courselendbackend.common;

/**
 * 表示"预期内的跳过"：例如没有逐字稿就不必继续切分。
 * 任务执行器会把它记成 DEGRADED 而不是 FAILED。
 */
public class StepSkippedException extends RuntimeException {

    public StepSkippedException(String message) {
        super(message);
    }
}
