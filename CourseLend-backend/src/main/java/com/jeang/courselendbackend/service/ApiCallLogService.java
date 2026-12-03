package com.jeang.courselendbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jeang.courselendbackend.entity.ApiCallLog;
import com.jeang.courselendbackend.mapper.ApiCallLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 调用台账：每次模型/媒体调用都落一行，供成本统计与论文实验使用。
 *
 * 记账失败不能影响主流程，所以整体 try/catch 吞掉。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApiCallLogService {

    private final ApiCallLogMapper apiCallLogMapper;
    private final ObjectMapper objectMapper;

    public void record(Long taskId, String provider, String model, String purpose,
                       Map<String, Object> params, Integer inputTokens, Integer outputTokens,
                       int durationMs, int costCents, String status) {
        try {
            ApiCallLog entity = new ApiCallLog();
            entity.setTaskId(taskId);
            entity.setProvider(provider);
            entity.setModel(model);
            entity.setPurpose(purpose);
            entity.setRequestParams(toJson(params));
            entity.setInputTokens(inputTokens);
            entity.setOutputTokens(outputTokens);
            entity.setDurationMs(durationMs);
            entity.setCostCents(costCents);
            entity.setStatus(status);
            apiCallLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("调用台账写入失败（不影响主流程）: {}", e.getMessage());
        }
    }

    /**
     * request_params 是 MySQL JSON 列，必须写合法 JSON 而不是 Map.toString()。
     */
    private String toJson(Map<String, Object> params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(params);
        } catch (Exception e) {
            return null;
        }
    }
}
