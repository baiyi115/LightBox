package com.natsu.lightbox.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EffectiveAiConfig {
    private String baseUrl;
    private String apiKey;
    private String model;
    private String embeddingModel;
    private String embeddingBaseUrl;
    private String embeddingApiKey;
    private boolean vectorSearchEnabled;
    private boolean enabled;
    private int dailyFreeQuota;

    public String getEffectiveEmbeddingBaseUrl() {
        return (embeddingBaseUrl != null && !embeddingBaseUrl.isBlank()) ? embeddingBaseUrl.trim() : baseUrl;
    }

    public String getEffectiveEmbeddingApiKey() {
        return (embeddingApiKey != null && !embeddingApiKey.isBlank()) ? embeddingApiKey.trim() : apiKey;
    }

    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.isBlank()
            && apiKey != null && !apiKey.isBlank()
            && model != null && !model.isBlank();
    }

    public boolean isEmbeddingConfigured() {
        String effBase = getEffectiveEmbeddingBaseUrl();
        String effKey = getEffectiveEmbeddingApiKey();
        return effBase != null && !effBase.isBlank()
            && effKey != null && !effKey.isBlank()
            && embeddingModel != null && !embeddingModel.isBlank();
    }
}
