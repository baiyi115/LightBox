package com.natsu.lightbox.service.ai;

import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class AiRateLimiter {

    private static final String BUCKET_KEY = "lightbox:ai:token-bucket";

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> tokenBucketScript;
    private final AiProperties aiProperties;

    @SuppressWarnings("unchecked")
    public AiRateLimiter(StringRedisTemplate redisTemplate, AiProperties aiProperties) {
        this.redisTemplate = redisTemplate;
        this.aiProperties = aiProperties;
        this.tokenBucketScript = new DefaultRedisScript<>();
        this.tokenBucketScript.setScriptSource(
                new ResourceScriptSource(new ClassPathResource("scripts/token_bucket_rate_limit.lua")));
        this.tokenBucketScript.setResultType(List.class);
    }

    public boolean tryAcquire() {
        AiProperties.RateLimit config = aiProperties.getRateLimit();
        if (config == null || !config.isEnabled()) {
            return true;
        }
        long now = System.currentTimeMillis();
        try {
            List<Long> result = redisTemplate.execute(
                    tokenBucketScript,
                    Collections.singletonList(BUCKET_KEY),
                    String.valueOf(config.getCapacity()),
                    String.valueOf(config.getRefillPerSecond()),
                    String.valueOf(now),
                    "1");
            return result == null || result.get(0) == 1L;
        } catch (Exception ex) {
            // Fail open: never let a Redis hiccup stall the AI pipeline.
            log.warn("AI rate limit check failed, allowing call", ex);
            return true;
        }
    }

    /**
     * Background-task variant: waits up to the configured acquire timeout and
     * throws when the bucket stays empty, so the outbox reschedules the task
     * with backoff instead of the call silently going over the limit.
     */
    public void acquireForTask() {
        AiProperties.RateLimit config = aiProperties.getRateLimit();
        long timeoutMillis = config != null ? config.getAcquireTimeout().toMillis() : 10_000L;
        if (!acquire(timeoutMillis)) {
            throw new IllegalStateException("AI rate limit token unavailable");
        }
    }

    public boolean acquire(long timeoutMillis) {
        AiProperties.RateLimit config = aiProperties.getRateLimit();
        if (config == null || !config.isEnabled()) {
            return true;
        }
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (tryAcquire()) {
                return true;
            }
            try {
                Thread.sleep(Math.min(200L, Math.max(1L, deadline - System.currentTimeMillis())));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return tryAcquire();
    }
}
