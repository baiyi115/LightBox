package com.natsu.lightbox.service.ai;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "lightbox.ai")
public class AiProperties {

    private boolean enabled;
    private boolean autoApplyTagsEnabled;
    private Duration answerCacheTtl = Duration.ofMinutes(10);
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration readTimeout = Duration.ofSeconds(15);
    private Duration taskTimeout = Duration.ofSeconds(15);
    private String baseUrl;
    private String apiKey;
    private String model;

    /**
     * Model for embedding (text vectorization).
     * Defaults to {@code model} if not explicitly set.
     */
    private String embeddingModel;

    /** Token-bucket rate limit for outbound AI calls in the async pipeline. */
    private RateLimit rateLimit = new RateLimit();

    /** Retry / dead-letter policy for async AI pipeline tasks. */
    private Pipeline pipeline = new Pipeline();

    @Data
    public static class RateLimit {
        /** Enable token-bucket limiting of AI calls. */
        private boolean enabled = true;
        /** Maximum burst capacity (tokens). */
        private int capacity = 5;
        /** Steady-state refill rate (tokens per second). */
        private double refillPerSecond = 2.0;
        /** Max time a pipeline task waits for a token before giving up. */
        private Duration acquireTimeout = Duration.ofSeconds(10);
    }

    @Data
    public static class Pipeline {
        /** Max attempts per task before it is sent to the dead-letter queue. */
        private int maxAttempts = 3;
        /** Base backoff between retries; doubles each attempt. */
        private Duration retryBackoff = Duration.ofMillis(500);
        /** TTL for idempotency keys, guarding against duplicate processing. */
        private Duration idempotencyTtl = Duration.ofHours(1);
        /** TTL for dead-letter records retained for inspection. */
        private Duration deadLetterTtl = Duration.ofDays(7);
    }

    /**
     * If not explicitly set, fall back to the primary model.
     */
    public String getEmbeddingModel() {
        if (embeddingModel != null && !embeddingModel.isBlank()) {
            return embeddingModel;
        }
        return model;
    }
}
