package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;

@Data
@TableName("transcript_sentence")
public class TranscriptSentence {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long videoId;

    private Integer seq;

    private Integer startMs;

    private Integer endMs;

    private String text;

    private BigDecimal confidence;
}
