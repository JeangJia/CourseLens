package com.jeang.courselendbackend.vo;

import com.jeang.courselendbackend.entity.Task;
import com.jeang.courselendbackend.entity.Video;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 工作台概览数据。
 */
@Data
public class StatsVO {

    private long videoCount;
    private long readyVideoCount;

    private long taskCount;
    /** 按状态分组的任务数 */
    private Map<String, Long> taskByStatus;

    private long outputCount;
    private long itemCount;
    private long knowledgePointCount;

    /** 模型调用次数（全部本地推理，无 API 费用） */
    private long llmCalls;

    private List<Task> recentTasks;
    private List<Video> recentVideos;
}
