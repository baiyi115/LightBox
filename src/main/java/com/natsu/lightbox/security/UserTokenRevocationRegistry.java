package com.natsu.lightbox.security;

import com.natsu.lightbox.mapper.AuthRevocationMapper;
import com.natsu.lightbox.mapper.AuthRevocationRow;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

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
            StringRedisTemplate redis, JwtProperties properties, AuthRevocationMapper revocations) {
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

    /**
     * Answers both revocation questions of one authenticated request in a single
     * query: whether this exact token (jti) was blacklisted, and whether it was
     * issued before the user's credential-change boundary. The rows share the
     * {@code auth_revocation} table and its expiry predicate, so the filter no
     * longer needs one SELECT per question.
     *
     * <p>MySQL stays authoritative, as in the single-key methods; Redis is only
     * consulted when the mapper was not wired (unit tests / legacy construction).
     */
    public boolean isRevoked(String tokenId, Long userId, Instant issuedAt) {
        boolean hasToken = StringUtils.hasText(tokenId);
        if (!hasToken && userId == null) {
            return false;
        }
        String tokenKey = hasToken ? TokenBlacklist.KEY_PREFIX + tokenId : null;
        String userKey = userId == null ? null : key(userId);
        List<String> keys = new ArrayList<>(2);
        if (tokenKey != null) {
            keys.add(tokenKey);
        }
        if (userKey != null) {
            keys.add(userKey);
        }
        if (revocations != null) {
            boolean tokenRevoked = false;
            Long boundary = null;
            for (AuthRevocationRow row : revocations.findActive(keys, java.time.LocalDateTime.now())) {
                if (tokenKey != null && tokenKey.equals(row.getRevocationKey())) {
                    tokenRevoked = true;
                } else if (userKey != null && userKey.equals(row.getRevocationKey())) {
                    boundary = row.getBoundaryMs();
                }
            }
            if (tokenRevoked) {
                return true;
            }
            return boundary != null && issuedAt != null && issuedAt.toEpochMilli() < boundary - CLOCK_SKEW_MILLIS;
        }
        try {
            List<String> values = stringRedisTemplate.opsForValue().multiGet(keys);
            if (values == null) {
                return false;
            }
            for (int index = 0; index < values.size(); index++) {
                String value = values.get(index);
                if (value == null) {
                    continue;
                }
                if (keys.get(index).equals(tokenKey)) {
                    return true;
                }
                if (issuedAt != null && issuedAt.toEpochMilli() < Long.parseLong(value) - CLOCK_SKEW_MILLIS) {
                    return true;
                }
            }
            return false;
        } catch (Exception ex) {
            log.warn("Failed to check revocations for userId={}", userId, ex);
            return false;
        }
    }

    private String key(Long userId) {
        return KEY_PREFIX + userId;
    }
}
