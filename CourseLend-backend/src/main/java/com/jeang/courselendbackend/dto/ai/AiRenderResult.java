package com.jeang.courselendbackend.dto.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiRenderResult(
        @JsonProperty("pptx_path") String pptxPath,
        @JsonProperty("page_count") int pageCount,
        @JsonProperty("template") String template,
        @JsonProperty("overflow_rate") double overflowRate,
        @JsonProperty("overflow_slides") List<Integer> overflowSlides
) {
}
