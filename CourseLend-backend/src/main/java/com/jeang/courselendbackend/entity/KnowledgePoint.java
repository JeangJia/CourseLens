package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("knowledge_point")
public class KnowledgePoint {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long videoId;

    private Long parentId;

    /** 1 / 1.2 / 1.2.3 */
    private String code;

    /** 1章节 2知识点 3子点 */
    private Integer level;

    private String title;

    private String summary;

    private Integer startMs;

    private Integer endMs;

    private Integer orderNo;

    private BigDecimal confidence;

    private LocalDateTime createdAt;
}
