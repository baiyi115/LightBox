package com.natsu.lightbox.security;

import com.natsu.lightbox.common.ClientIpResolver;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Component
public class LoginAttemptLimiter {

    private static final String KEY_PREFIX = "lightbox:security:login-fail:";
    private static final String UNKNOWN_IP = "unknown";
    private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> INCREMENT_WITH_TTL =
            new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                    "local v = redis.call('INCR', KEYS[1]) "
                            + "if v == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end "
                            + "return v",
                    Long.class);

    private final StringRedisTemplate stringRedisTemplate;
    private final LoginRateLimitProperties properties;
    private final ClientIpResolver clientIpResolver;

    public LoginAttemptLimiter(
            StringRedisTemplate stringRedisTemplate,
            LoginRateLimitProperties properties,
            ClientIpResolver clientIpResolver) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
        this.clientIpResolver = clientIpResolver;
    }

    public void checkAllowed(String username) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            String attempts = stringRedisTemplate.opsForValue().get(buildKey(username));
            if (StringUtils.hasText(attempts) && Integer.parseInt(attempts) >= properties.getMaxFailures()) {
                throw new BusinessException(
                        ResultCode.TOO_MANY_REQUESTS, "Too many failed login attempts, please try again later");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Failed to check login rate limit, username={}", username, ex);
        }
    }

    public void recordFailure(String username) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            // Atomic INCR + conditional PEXPIRE: separate increment/expire calls could
            // leave a key without TTL (permanent lock) if the process died in between.
            Long attempts = stringRedisTemplate.execute(
                    INCREMENT_WITH_TTL,
                    java.util.List.of(buildKey(username)),
                    String.valueOf(properties.getLockTtl().toMillis()));
            if (attempts != null) {
                log.debug("Login failure recorded, attempts={}", attempts);
            }
        } catch (Exception ex) {
            log.warn("Failed to record login failure, username={}", username, ex);
        }
    }

    public void clear(String username) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            stringRedisTemplate.delete(buildKey(username));
        } catch (Exception ex) {
            log.warn("Failed to clear login failure counter, username={}", username, ex);
        }
    }

    private String buildKey(String username) {
        String normalizedUsername = username == null ? "" : username.trim().toLowerCase();
        String raw = normalizedUsername + ":" + resolveClientIp();
        return KEY_PREFIX + DigestUtils.md5DigestAsHex(raw.getBytes(StandardCharsets.UTF_8));
    }

    private String resolveClientIp() {
        RequestAttributes requestAttributes = RequestContextHolder.getRequestAttributes();
        if (!(requestAttributes instanceof ServletRequestAttributes servletRequestAttributes)) {
            return UNKNOWN_IP;
        }
        String resolved = clientIpResolver.resolve(servletRequestAttributes.getRequest());
        return StringUtils.hasText(resolved) ? resolved : UNKNOWN_IP;
    }
}
