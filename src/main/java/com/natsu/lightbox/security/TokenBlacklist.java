package com.natsu.lightbox.security;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Revocation list for stateless JWTs, keyed by the token id ({@code jti}).
 *
 * <p>On logout the token's {@code jti} is stored in Redis with a TTL equal to the
 * token's remaining lifetime, so the entry expires exactly when the token would
 * have expired anyway and the list never grows unbounded.
 *
 * <p>Reads fail open: if Redis is unavailable we treat the token as not revoked,
 * consistent with the other rate limiters in this project. The trade-off is that a
 * logged-out token could still be accepted during a Redis outage; for this app that
 * is preferable to locking every request out when Redis hiccups.
 */
@Slf4j
@Component
public class TokenBlacklist {

    private static final String KEY_PREFIX = "lightbox:security:jwt-blacklist:";

    private final StringRedisTemplate stringRedisTemplate;

    public TokenBlacklist(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void revoke(String tokenId, Duration remainingTtl) {
        if (!StringUtils.hasText(tokenId) || remainingTtl == null
            || remainingTtl.isZero() || remainingTtl.isNegative()) {
            return;
        }
        try {
            stringRedisTemplate.opsForValue().set(buildKey(tokenId), "1", remainingTtl);
        } catch (Exception ex) {
            log.warn("Failed to revoke token, jti={}", tokenId, ex);
        }
    }

    public boolean isRevoked(String tokenId) {
        if (!StringUtils.hasText(tokenId)) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.hasKey(buildKey(tokenId)));
        } catch (Exception ex) {
            log.warn("Failed to check token blacklist, jti={}", tokenId, ex);
            return false;
        }
    }

    private String buildKey(String tokenId) {
        return KEY_PREFIX + tokenId;
    }
}
