package com.natsu.lightbox.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiPipelineDeadLetterResponse {

    private String task;
    private Long noteId;
    private Long userId;
    private String fingerprint;
    private Long timestamp;
    private String reason;
}
