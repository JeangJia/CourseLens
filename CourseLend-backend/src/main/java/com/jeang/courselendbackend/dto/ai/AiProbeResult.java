package com.jeang.courselendbackend.dto.ai;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 对应 Python /internal/probe 的响应（snake_case）。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiProbeResult(
        @JsonProperty("duration_ms") long durationMs,
        @JsonProperty("format") String format,
        @JsonProperty("has_audio") boolean hasAudio,
        @JsonProperty("video_codec") String videoCodec,
        @JsonProperty("width") Integer width,
        @JsonProperty("height") Integer height,
        @JsonProperty("size_bytes") Long sizeBytes
) {
}
