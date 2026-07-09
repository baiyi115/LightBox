package com.natsu.lightbox.service;

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiRateLimiter;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class AiPipelineTaskRunner {

    private static final String IDEMPOTENCY_KEY_PREFIX = "lightbox:ai:pipeline:done:";
    private static final String DEAD_LETTER_KEY = "lightbox:ai:pipeline:dlq";
    private static final long MAX_DLQ_SIZE = 500L;

    private final StringRedisTemplate redisTemplate;
    private final AiRateLimiter aiRateLimiter;
    private final AiProperties aiProperties;

    public AiPipelineTaskRunner(StringRedisTemplate redisTemplate,
                                AiRateLimiter aiRateLimiter,
                                AiProperties aiProperties) {
        this.redisTemplate = redisTemplate;
        this.aiRateLimiter = aiRateLimiter;
        this.aiProperties = aiProperties;
    }

    public void run(String task, Long noteId, String fingerprint, Runnable work) {
        if (noteId == null) {
            return;
        }
        String idempotencyKey = IDEMPOTENCY_KEY_PREFIX + task + ":" + noteId + ":" + fingerprint;
        if (isAlreadyProcessed(idempotencyKey)) {
            log.debug("AI pipeline task '{}' already processed for noteId={}, skip", task, noteId);
            return;
        }

        int maxAttempts = pipelineConfig().getMaxAttempts();
        Exception lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (!acquireToken()) {
                lastError = new IllegalStateException("rate limit token unavailable");
                log.warn("AI pipeline task '{}' could not acquire rate-limit token for noteId={}, attempt={}",
                    task, noteId, attempt);
                if (attempt < maxAttempts) {
                    backoff(attempt);
                }
                continue;
            }
            try {
                work.run();
                markProcessed(idempotencyKey);
                return;
            } catch (Exception ex) {
                lastError = ex;
                log.warn("AI pipeline task '{}' failed for noteId={} (attempt {}/{}), reason={}",
                    task, noteId, attempt, maxAttempts, ex.getMessage());
                if (attempt < maxAttempts) {
                    backoff(attempt);
                }
            }
        }

        deadLetter(task, noteId, fingerprint, lastError);
    }

    private boolean acquireToken() {
        long timeoutMillis = aiProperties.getRateLimit() != null
            ? aiProperties.getRateLimit().getAcquireTimeout().toMillis()
            : 10_000L;
        return aiRateLimiter.acquire(timeoutMillis);
    }

    private boolean isAlreadyProcessed(String key) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(key));
        } catch (Exception ex) {
            log.warn("Idempotency check failed for key={}, proceeding", key, ex);
            return false;
        }
    }

    private void markProcessed(String key) {
        try {
            redisTemplate.opsForValue().set(key, "1", pipelineConfig().getIdempotencyTtl());
        } catch (Exception ex) {
            log.warn("Failed to mark idempotency key={}", key, ex);
        }
    }

    private void backoff(int attempt) {
        long baseMillis = pipelineConfig().getRetryBackoff().toMillis();
        long delay = baseMillis * (1L << (attempt - 1));
        try {
            TimeUnit.MILLISECONDS.sleep(delay);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void deadLetter(String task, Long noteId, String fingerprint, Exception error) {
        String reason = error != null ? error.getMessage() : "unknown";
        log.error("AI pipeline task '{}' exhausted retries for noteId={}, dead-lettering. reason={}",
            task, noteId, reason);
        try {
            String entry = String.format("{\"task\":\"%s\",\"noteId\":%d,\"fingerprint\":\"%s\",\"ts\":%d,\"reason\":\"%s\"}",
                task, noteId, fingerprint, System.currentTimeMillis(), sanitize(reason));
            redisTemplate.opsForList().leftPush(DEAD_LETTER_KEY, entry);
            redisTemplate.opsForList().trim(DEAD_LETTER_KEY, 0, MAX_DLQ_SIZE - 1);
        } catch (Exception ex) {
            log.warn("Failed to push dead-letter entry for noteId={}", noteId, ex);
        }
    }

    private String sanitize(String value) {
        return value == null ? "" : value.replace('"', '\'').replace('\n', ' ');
    }

    private AiProperties.Pipeline pipelineConfig() {
        return aiProperties.getPipeline() != null ? aiProperties.getPipeline() : new AiProperties.Pipeline();
    }
}
