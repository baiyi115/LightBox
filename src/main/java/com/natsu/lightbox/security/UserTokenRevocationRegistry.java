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
 * after which no pre-change token can still be alive anyway. MySQL is the
 * production authority; cache loss cannot reset the revocation boundary.
 */
@Slf4j
@Component
public class UserTokenRevocationRegistry {

    static final String KEY_PREFIX = "lightbox:security:tokens-revoked-before:";
    private static final long CLOCK_SKEW_MILLIS = 1000;

    private final StringRedisTemplate stringRedisTemplate;
    private final JwtProperties jwtProperties;

    private com.natsu.lightbox.mapper.AuthRevocationMapper revocations;

    @org.springframework.beans.factory.annotation.Autowired
    public UserTokenRevocationRegistry(
            StringRedisTemplate redis,
            JwtProperties properties,
            com.natsu.lightbox.mapper.AuthRevocationMapper revocations) {
        this(redis, properties);
        this.revocations = revocations;
    }

    public UserTokenRevocationRegistry(StringRedisTemplate stringRedisTemplate, JwtProperties jwtProperties) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.jwtProperties = jwtProperties;
    }

    public void revokeTokensIssuedBefore(Long userId) {
        if (userId == null) {
            return;
        }
        long boundary = System.currentTimeMillis();
        if (revocations != null)
            revocations.save(
                    key(userId),
                    boundary,
                    java.time.LocalDateTime.now()
                            .plus(jwtProperties.getAccessTokenTtl())
                            .plusMinutes(5));
        try {
            stringRedisTemplate
                    .opsForValue()
                    .set(
                            key(userId),
                            String.valueOf(boundary),
                            jwtProperties.getAccessTokenTtl().plus(Duration.ofMinutes(5)));
        } catch (Exception ex) {
            log.warn("Failed to record token revocation boundary for userId={}", userId, ex);
        }
    }

    public boolean isRevoked(Long userId, Instant issuedAt) {
        if (userId == null || issuedAt == null) {
            return false;
        }
        if (revocations != null) {
            Long boundary = revocations.find(key(userId), java.time.LocalDateTime.now());
            return boundary != null && issuedAt.toEpochMilli() < boundary - CLOCK_SKEW_MILLIS;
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
