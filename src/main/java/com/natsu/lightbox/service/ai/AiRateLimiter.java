package com.natsu.lightbox.service.ai;

import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * Token-bucket rate limiter for outbound AI calls, shared across all pipeline
 * workers via Redis. Guards the AI provider from concurrent call bursts that
 * would exceed the account's token/QPS quota.
 *
 * <p>Token bucket is chosen over sliding window here because it permits short
 * bursts (up to {@code capacity}) while enforcing a steady average rate
 * ({@code refillRatePerSecond}) — the natural fit for smoothing bursty async
 * pipeline traffic against a provider quota.
 */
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

    /**
     * Try to acquire one token without blocking.
     *
     * @return true if a token was granted, false if the bucket is empty.
     */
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
     * Block until a token becomes available or the timeout elapses.
     *
     * @param timeoutMillis maximum time to wait for a token.
     * @return true if a token was acquired within the timeout.
     */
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
