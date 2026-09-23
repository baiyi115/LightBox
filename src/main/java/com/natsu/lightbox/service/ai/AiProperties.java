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
    private Duration readTimeout = Duration.ofSeconds(120);
    private Duration taskTimeout = Duration.ofSeconds(30);
    private String baseUrl;
    private String apiKey;
    private String model;
    private String embeddingModel = "text-embedding-3-small";
    /** Optional dedicated embeddings endpoint/credentials; blank reuses the chat ones. */
    private String embeddingBaseUrl;
    private String embeddingApiKey;
    private boolean vectorSearchEnabled = true;

    private Context context = new Context();

    private RateLimit rateLimit = new RateLimit();

    private Pipeline pipeline = new Pipeline();

    private Retention retention = new Retention();

    @Data
    public static class Context {
        private int maxHistoryMessages = 20;
        private int maxHistoryTokens = 6000;
        private int maxRequestTokens = 12000;
        private int maxToolResultTokens = 1500;
    }

    @Data
    public static class RateLimit {
        private boolean enabled = true;
        private int capacity = 5;
        private double refillPerSecond = 2.0;
        private Duration acquireTimeout = Duration.ofSeconds(10);
    }

    @Data
    public static class Pipeline {
        private int maxAttempts = 3;
        private Duration retryBackoff = Duration.ofMillis(500);
        private Duration lockTtl = Duration.ofMinutes(5);
        private Duration idempotencyTtl = Duration.ofHours(1);
    }

    @Data
    public static class Retention {
        /** agent_run_event rows older than this are purged daily. */
        private int agentEventDays = 30;
    }

}
