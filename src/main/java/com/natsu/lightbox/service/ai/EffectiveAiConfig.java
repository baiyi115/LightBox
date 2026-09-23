package com.natsu.lightbox.service.ai;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class EffectiveAiConfig {
    private String baseUrl;
    private String apiKey;
    private String model;
    private boolean enabled;
    private int dailyFreeQuota;
    private String embeddingBaseUrl;
    private String embeddingApiKey;

    public boolean isConfigured() {
        return baseUrl != null && !baseUrl.isBlank()
            && apiKey != null && !apiKey.isBlank()
            && model != null && !model.isBlank();
    }

    /**
     * Embeddings are often served by a different provider than chat — the chat
     * provider may not expose an embeddings endpoint at all — so a dedicated
     * base URL wins when set; otherwise the chat endpoint is reused.
     */
    public String getEffectiveEmbeddingBaseUrl() {
        return embeddingBaseUrl != null && !embeddingBaseUrl.isBlank() ? embeddingBaseUrl : baseUrl;
    }

    public String getEffectiveEmbeddingApiKey() {
        return embeddingApiKey != null && !embeddingApiKey.isBlank() ? embeddingApiKey : apiKey;
    }
}
