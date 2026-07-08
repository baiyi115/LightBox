package com.natsu.lightbox.security;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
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

    private final StringRedisTemplate stringRedisTemplate;
    private final LoginRateLimitProperties properties;

    public LoginAttemptLimiter(StringRedisTemplate stringRedisTemplate, LoginRateLimitProperties properties) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.properties = properties;
    }

    public void checkAllowed(String username) {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            String attempts = stringRedisTemplate.opsForValue().get(buildKey(username));
            if (StringUtils.hasText(attempts) && Integer.parseInt(attempts) >= properties.getMaxFailures()) {
                throw new BusinessException(ResultCode.TOO_MANY_REQUESTS,
                    "Too many failed login attempts, please try again later");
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
            String key = buildKey(username);
            Long attempts = stringRedisTemplate.opsForValue().increment(key);
            if (attempts != null && attempts == 1L) {
                stringRedisTemplate.expire(key, properties.getLockTtl());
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
        HttpServletRequest request = servletRequestAttributes.getRequest();
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwardedFor)) {
            return forwardedFor.split(",")[0].trim();
        }
        String realIp = request.getHeader("X-Real-IP");
        if (StringUtils.hasText(realIp)) {
            return realIp.trim();
        }
        return request.getRemoteAddr();
    }
}
