package com.natsu.lightbox.security;

import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Tracks the moment a user's credentials changed (password change / deactivation),
 * so access tokens issued before that moment can be rejected even though their
 * individual jtis were never blacklisted. Keys expire after the access-token TTL,
 * after which no pre-change token can still be alive anyway. Fail-open on Redis
 * errors, mirroring {@link TokenBlacklist}.
 */
@Slf4j
@Component
public class UserTokenRevocationRegistry {

    static final String KEY_PREFIX = "lightbox:security:tokens-revoked-before:";
    private static final long CLOCK_SKEW_MILLIS = 1000;

    private final StringRedisTemplate stringRedisTemplate;
    private final JwtProperties jwtProperties;

    public UserTokenRevocationRegistry(StringRedisTemplate stringRedisTemplate, JwtProperties jwtProperties) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.jwtProperties = jwtProperties;
    }

    public void revokeTokensIssuedBefore(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            stringRedisTemplate.opsForValue().set(
                key(userId),
                String.valueOf(System.currentTimeMillis()),
                jwtProperties.getAccessTokenTtl().plus(Duration.ofMinutes(5)));
        } catch (Exception ex) {
            log.warn("Failed to record token revocation boundary for userId={}", userId, ex);
        }
    }

    public boolean isRevoked(Long userId, Instant issuedAt) {
        if (userId == null || issuedAt == null) {
            return false;
        }
        try {
            String boundary = stringRedisTemplate.opsForValue().get(key(userId));
            if (boundary == null) {
                return false;
            }
            long boundaryMillis = Long.parseLong(boundary);
            return issuedAt.toEpochMilli() < boundaryMillis - CLOCK_SKEW_MILLIS;
        } catch (Exception ex) {
            log.warn("Failed to check token revocation boundary for userId={}", userId, ex);
            return false;
        }
    }

    private String key(Long userId) {
        return KEY_PREFIX + userId;
    }
}
