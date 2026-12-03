package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("video")
public class Video {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String title;

    /** UPLOAD / LINK */
    private String sourceType;

    private String sourceUrl;

    private String filePath;

    private String audioPath;

    private Integer durationMs;

    private String format;

    private Boolean hasAudio;

    private Long sizeBytes;

    /** REGISTERED / READY / INVALID */
    private String status;

    private Long createdBy;

    private LocalDateTime createdAt;
}
