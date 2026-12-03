package com.jeang.courselendbackend.dto;

import lombok.Data;

@Data
public class VideoGlossaryRequest {

    /** 逗号分隔的术语表，传空字符串表示清空 */
    private String glossary;

    /** 保存后是否清空逐字稿并重新执行任务 */
    private Boolean retranscribe = Boolean.FALSE;
}
