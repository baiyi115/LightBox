package com.natsu.lightbox.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminAiConfigTestResponse {
    private Boolean success;
    private String message;
    private Long latencyMs;
    private String model;
    private Integer dimension;
}
