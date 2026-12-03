package com.jeang.courselendbackend.controller;

import com.jeang.courselendbackend.client.AiServiceClient;
import com.jeang.courselendbackend.common.Result;
import com.jeang.courselendbackend.service.StatsService;
import com.jeang.courselendbackend.vo.StatsVO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final JdbcTemplate jdbcTemplate;
    private final AiServiceClient aiServiceClient;
    private final StatsService statsService;

    public SystemController(JdbcTemplate jdbcTemplate, AiServiceClient aiServiceClient,
                            StatsService statsService) {
        this.jdbcTemplate = jdbcTemplate;
        this.aiServiceClient = aiServiceClient;
        this.statsService = statsService;
    }

    /**
     * 工作台概览：视频/任务/产出/成本。
     */
    @GetMapping("/stats")
    public Result<StatsVO> stats() {
        return Result.ok(statsService.overview());
    }

    /**
     * 健康检查：数据库连通性 + 薄 AI 服务可达性。
     */
    @GetMapping("/health")
    public Result<Map<String, Object>> health() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", "UP");
        data.put("time", LocalDateTime.now());

        try {
            Integer one = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            data.put("database", one != null && one == 1 ? "UP" : "DOWN");
        } catch (Exception e) {
            data.put("database", "DOWN");
            data.put("databaseError", e.getMessage());
        }

        try {
            Map<String, Object> ai = aiServiceClient.health();
            data.put("aiService", ai != null ? ai.getOrDefault("status", "UP") : "UNKNOWN");
            data.put("aiFfmpeg", ai != null ? ai.get("ffmpeg") : null);
            data.put("aiAsr", ai != null ? ai.get("asr") : null);
            data.put("aiAsrModel", ai != null ? ai.get("asrModel") : null);
        } catch (Exception e) {
            data.put("aiService", "DOWN");
        }

        return Result.ok(data);
    }
}
