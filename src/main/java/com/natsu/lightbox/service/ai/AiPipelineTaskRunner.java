package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.vo.AiPipelineDeadLetterResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class AiPipelineTaskRunner {

    private static final String IDEMPOTENCY_KEY_PREFIX = "lightbox:ai:pipeline:done:";
    private static final String IN_FLIGHT_KEY_PREFIX = "lightbox:ai:pipeline:lock:";
    private static final String DEAD_LETTER_KEY = "lightbox:ai:pipeline:dlq";
    private static final long MAX_DLQ_SIZE = 500L;
    private static final int MAX_DLQ_READ_LIMIT = 100;
    private static final DefaultRedisScript<Long> RELEASE_LOCK_SCRIPT = new DefaultRedisScript<>(
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
        Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AiRateLimiter aiRateLimiter;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public AiPipelineTaskRunner(StringRedisTemplate redisTemplate,
                                AiRateLimiter aiRateLimiter,
                                AiProperties aiProperties,
                                ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.aiRateLimiter = aiRateLimiter;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    public void run(String task, Long noteId, Long userId, String fingerprint, Runnable work) {
        if (noteId == null || userId == null) {
            return;
        }
        String idempotencyKey = IDEMPOTENCY_KEY_PREFIX + task + ":" + noteId + ":" + fingerprint;
        if (isAlreadyProcessed(idempotencyKey)) {
            log.debug("AI pipeline task '{}' already processed for noteId={}, skip", task, noteId);
            return;
        }

        String lockKey = IN_FLIGHT_KEY_PREFIX + task + ":" + noteId + ":" + fingerprint;
        String lockToken = UUID.randomUUID().toString();
        Boolean lockAcquired = acquireInFlightLock(lockKey, lockToken);
        if (Boolean.FALSE.equals(lockAcquired)) {
            log.debug("AI pipeline task '{}' is already running for noteId={}, skip", task, noteId);
            return;
        }

        try {
            runLocked(task, noteId, userId, fingerprint, work, idempotencyKey);
        } finally {
            if (Boolean.TRUE.equals(lockAcquired)) {
                releaseInFlightLock(lockKey, lockToken);
            }
        }
    }

    /** Durable tasks own retries and dead letters; this boundary never swallows failure. */
    public void runPersistent(String task, Long noteId, Long userId, String fingerprint, Runnable work) {
        if (noteId == null || userId == null) throw new IllegalArgumentException("Task identity required");
        if (!acquireToken()) throw new IllegalStateException("AI rate limit token unavailable");
        work.run();
    }

    public List<AiPipelineDeadLetterResponse> recentDeadLetters(Long userId, int limit) {
        if (userId == null) {
            return List.of();
        }
        int normalizedLimit = Math.max(1, Math.min(limit, MAX_DLQ_READ_LIMIT));
        try {
            List<String> entries = redisTemplate.opsForList()
                .range(DEAD_LETTER_KEY, 0, MAX_DLQ_SIZE - 1);
            if (entries == null || entries.isEmpty()) {
                return List.of();
            }
            List<AiPipelineDeadLetterResponse> result = new ArrayList<>(entries.size());
            for (String entry : entries) {
                try {
                    AiPipelineDeadLetterResponse deadLetter = objectMapper.readValue(
                        entry, AiPipelineDeadLetterResponse.class);
                    if (userId.equals(deadLetter.getUserId())) {
                        result.add(deadLetter);
                        if (result.size() >= normalizedLimit) {
                            break;
                        }
                    }
                } catch (Exception ex) {
                    log.warn("Skip malformed AI pipeline dead-letter entry: {}", oneLine(ex.getMessage()));
                }
            }
            return result;
        } catch (Exception ex) {
            log.warn("Failed to read AI pipeline dead-letter entries", ex);
            return List.of();
        }
    }

    private void runLocked(String task, Long noteId, Long userId, String fingerprint,
                           Runnable work, String idempotencyKey) {
        if (isAlreadyProcessed(idempotencyKey)) {
            log.debug("AI pipeline task '{}' already processed after locking for noteId={}, skip", task, noteId);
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

        deadLetter(task, noteId, userId, fingerprint, lastError);
    }

    private Boolean acquireInFlightLock(String key, String token) {
        try {
            return redisTemplate.opsForValue().setIfAbsent(key, token, pipelineConfig().getLockTtl());
        } catch (Exception ex) {
            log.warn("Failed to acquire AI pipeline lock key={}, proceeding without lock", key, ex);
            return null;
        }
    }

    private void releaseInFlightLock(String key, String token) {
        try {
            redisTemplate.execute(RELEASE_LOCK_SCRIPT, List.of(key), token);
        } catch (Exception ex) {
            log.warn("Failed to release AI pipeline lock key={}", key, ex);
        }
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

    private void deadLetter(String task, Long noteId, Long userId, String fingerprint, Exception error) {
        String reason = error != null ? error.getMessage() : "unknown";
        log.error("AI pipeline task '{}' exhausted retries for noteId={}, dead-lettering. reason={}",
            task, noteId, reason);
        try {
            String entry = objectMapper.writeValueAsString(AiPipelineDeadLetterResponse.builder()
                .task(task)
                .noteId(noteId)
                .userId(userId)
                .fingerprint(fingerprint)
                .timestamp(System.currentTimeMillis())
                .reason(reason)
                .build());
            redisTemplate.opsForList().leftPush(DEAD_LETTER_KEY, entry);
            redisTemplate.opsForList().trim(DEAD_LETTER_KEY, 0, MAX_DLQ_SIZE - 1);
        } catch (Exception ex) {
            log.warn("Failed to push dead-letter entry for noteId={}", noteId, ex);
        }
    }

    private AiProperties.Pipeline pipelineConfig() {
        return aiProperties.getPipeline() != null ? aiProperties.getPipeline() : new AiProperties.Pipeline();
    }

    private String oneLine(String value) {
        return value == null ? "" : value.replace('\n', ' ').replace('\r', ' ');
    }
}
