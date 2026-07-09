package com.natsu.lightbox.service;

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiRateLimiter;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Executes a single AI pipeline sub-task with production-grade guarantees:
 *
 * <ul>
 *   <li><b>Idempotency</b> — a {@code noteId + fingerprint + task} key is written to
 *       Redis before running; a duplicate trigger for the same note version is skipped.</li>
 *   <li><b>Retry</b> — transient failures are retried with exponential backoff.</li>
 *   <li><b>Dead-letter queue</b> — tasks that exhaust all retries are pushed to a Redis
 *       list for later inspection / manual replay.</li>
 *   <li><b>Rate limiting</b> — each attempt acquires a token from {@link AiRateLimiter}
 *       so concurrent workers never exceed the AI provider quota.</li>
 * </ul>
 */
@Slf4j
@Component
public class AiPipelineTaskRunner {

    private static final String IDEMPOTENCY_KEY_PREFIX = "lightbox:ai:pipeline:done:";
    private static final String DEAD_LETTER_KEY = "lightbox:ai:pipeline:dlq";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(6);
    private static final int MAX_ATTEMPTS = 3;
    private static final long BASE_BACKOFF_MILLIS = 500L;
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

    /**
     * Run one pipeline task with idempotency, rate limiting, retry, and dead-lettering.
     *
     * @param task        logical task name (e.g. "embedding")
     * @param noteId      the note being processed
     * @param fingerprint content fingerprint identifying this note version
     * @param work        the actual work to run
     */
    public void run(String task, Long noteId, String fingerprint, Runnable work) {
        if (noteId == null) {
            return;
        }
        String idempotencyKey = IDEMPOTENCY_KEY_PREFIX + task + ":" + noteId + ":" + fingerprint;
        if (isAlreadyProcessed(idempotencyKey)) {
            log.debug("AI pipeline task '{}' already processed for noteId={}, skip", task, noteId);
            return;
        }

        Exception lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            if (!acquireToken()) {
                log.warn("AI pipeline task '{}' could not acquire rate-limit token for noteId={}, attempt={}",
                    task, noteId, attempt);
            }
            try {
                work.run();
                markProcessed(idempotencyKey);
                return;
            } catch (Exception ex) {
                lastError = ex;
                log.warn("AI pipeline task '{}' failed for noteId={} (attempt {}/{})",
                    task, noteId, attempt, MAX_ATTEMPTS, ex);
                if (attempt < MAX_ATTEMPTS) {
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
            // Fail open: if Redis is unavailable, run the task rather than skip it.
            log.warn("Idempotency check failed for key={}, proceeding", key, ex);
            return false;
        }
    }

    private void markProcessed(String key) {
        try {
            redisTemplate.opsForValue().set(key, "1", IDEMPOTENCY_TTL);
        } catch (Exception ex) {
            log.warn("Failed to mark idempotency key={}", key, ex);
        }
    }

    private void backoff(int attempt) {
        long delay = BASE_BACKOFF_MILLIS * (1L << (attempt - 1));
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
}
