package com.natsu.lightbox.security;

import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Durable JWT revocations. MySQL is authoritative in production; Redis is a
 * best-effort mirror. Failure to read the authority propagates instead of
 * accepting a token whose revocation state cannot be established.
 */
@Slf4j
@Component
public class TokenBlacklist {

    private static final String KEY_PREFIX = "lightbox:security:jwt-blacklist:";

    private final StringRedisTemplate stringRedisTemplate;

    private com.natsu.lightbox.mapper.AuthRevocationMapper revocations;

    @org.springframework.beans.factory.annotation.Autowired
    public TokenBlacklist(StringRedisTemplate redis, com.natsu.lightbox.mapper.AuthRevocationMapper revocations) {
        this(redis);
        this.revocations = revocations;
    }

    public TokenBlacklist(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void revoke(String tokenId, Duration remainingTtl) {
        if (!StringUtils.hasText(tokenId)
                || remainingTtl == null
                || remainingTtl.isZero()
                || remainingTtl.isNegative()) {
            return;
        }
        if (revocations != null)
            revocations.save(
                    buildKey(tokenId), 1L, java.time.LocalDateTime.now().plus(remainingTtl));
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
        if (revocations != null) return revocations.find(buildKey(tokenId), java.time.LocalDateTime.now()) != null;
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
