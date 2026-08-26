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
    private boolean enabled;
    private int dailyFreeQuota;

    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.isBlank()
            && apiKey != null && !apiKey.isBlank()
            && model != null && !model.isBlank();
    }
}
