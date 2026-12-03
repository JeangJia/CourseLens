package com.jeang.courselendbackend.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.jeang.courselendbackend.entity.ApiCallLog;
import com.jeang.courselendbackend.entity.KnowledgePoint;
import com.jeang.courselendbackend.entity.Output;
import com.jeang.courselendbackend.entity.OutputItem;
import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.Video;
import com.jeang.courselendbackend.mapper.ApiCallLogMapper;
import com.jeang.courselendbackend.mapper.KnowledgePointMapper;
import com.jeang.courselendbackend.mapper.OutputItemMapper;
import com.jeang.courselendbackend.mapper.OutputMapper;
import com.jeang.courselendbackend.mapper.TaskMapper;
import com.jeang.courselendbackend.mapper.VideoMapper;
import com.jeang.courselendbackend.vo.StatsVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class StatsService {

    private final VideoMapper videoMapper;
    private final TaskMapper taskMapper;
    private final OutputMapper outputMapper;
    private final OutputItemMapper outputItemMapper;
    private final KnowledgePointMapper knowledgePointMapper;
    private final ApiCallLogMapper apiCallLogMapper;

    public StatsVO overview() {
        StatsVO vo = new StatsVO();

        vo.setVideoCount(videoMapper.selectCount(Wrappers.<Video>lambdaQuery()));
        vo.setReadyVideoCount(videoMapper.selectCount(Wrappers.<Video>lambdaQuery()
                .eq(Video::getStatus, "READY")));

        vo.setTaskCount(taskMapper.selectCount(Wrappers.<Task>lambdaQuery()));
        vo.setTaskByStatus(countByStatus());

        vo.setOutputCount(outputMapper.selectCount(Wrappers.<Output>lambdaQuery()));
        vo.setItemCount(outputItemMapper.selectCount(Wrappers.<OutputItem>lambdaQuery()));
        vo.setKnowledgePointCount(knowledgePointMapper.selectCount(
                Wrappers.<KnowledgePoint>lambdaQuery()));

        vo.setLlmCalls(apiCallLogMapper.selectCount(Wrappers.<ApiCallLog>lambdaQuery()));

        vo.setRecentTasks(taskMapper.selectList(Wrappers.<Task>lambdaQuery()
                .orderByDesc(Task::getId).last("limit 5")));
        vo.setRecentVideos(videoMapper.selectList(Wrappers.<Video>lambdaQuery()
                .orderByDesc(Video::getId).last("limit 5")));

        return vo;
    }

    private Map<String, Long> countByStatus() {
        Map<String, Long> result = new HashMap<>();
        List<Map<String, Object>> rows = taskMapper.selectMaps(Wrappers.<Task>query()
                .select("status", "count(*) as cnt")
                .groupBy("status"));
        for (Map<String, Object> row : rows) {
            Object status = row.get("status");
            Object cnt = row.get("cnt");
            if (status != null) {
                result.put(String.valueOf(status), cnt == null ? 0L : ((Number) cnt).longValue());
            }
        }
        return result;
    }
}
