package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("output_item")
public class OutputItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long outputId;

    private Long knowledgePointId;

    /** 证据句ID，无证据则判定编造 */
    private Long sentenceId;

    /** POINT / CARD / TERM / ERROR_POINT / SLIDE */
    private String itemType;

    private String title;

    private String content;

    private Integer startMs;

    private Integer endMs;

    private String evidenceText;

    private Integer pageNo;

    private Boolean editedByUser;

    private LocalDateTime createdAt;
}
