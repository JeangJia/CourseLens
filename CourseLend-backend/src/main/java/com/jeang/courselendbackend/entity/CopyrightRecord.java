package com.jeang.courselendbackend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("copyright_record")
public class CopyrightRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long videoId;

    /** SELF_RECORDED / CC / PROVIDER_AUTHORIZED / LINK_ONLY */
    private String licenseType;

    private String licenseNote;

    private String evidencePath;

    private Long confirmedBy;

    private LocalDateTime confirmedAt;
}
