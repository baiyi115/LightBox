package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminAiConfigResponse {
    private String baseUrl;
    private String apiKey;
    private String model;
    private String embeddingModel;
    private String embeddingBaseUrl;
    private String embeddingApiKey;
    private Boolean hasEmbeddingApiKey;
    private Boolean vectorSearchEnabled;
    private Boolean enabled;
    private Integer dailyFreeQuota;
    private Boolean configured;
    private Long updatedBy;
    private LocalDateTime updatedAt;
}
