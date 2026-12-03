package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("output")
public class Output {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long taskId;

    private Long videoId;

    /** SUMMARY / CARDS / PPT */
    private String outputType;

    private Integer version;

    /** OK / DEGRADED / FAILED */
    private String status;

    /** JSON 字符串：总结正文或 PPT 大纲 */
    private String content;

    private String filePath;

    private String modelName;

    private String modelVersion;

    private Boolean aiFlag;

    private LocalDateTime createdAt;
}
