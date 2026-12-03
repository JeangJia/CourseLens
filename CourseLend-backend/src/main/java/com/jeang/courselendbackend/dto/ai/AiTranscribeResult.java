package com.jeang.courselendbackend.dto.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AiTranscribeResult(
        String language,
        @JsonProperty("duration_ms") long durationMs,
        String model,
        List<Segment> segments
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Segment(
            @JsonProperty("start_ms") int startMs,
            @JsonProperty("end_ms") int endMs,
            String text
    ) {
    }
}
