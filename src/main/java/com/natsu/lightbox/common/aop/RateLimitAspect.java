package com.natsu.lightbox.common.aop;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Aspect
@Component
public class RateLimitAspect {

    private static final String KEY_PREFIX = "lightbox:ratelimit:";
    private static final Pattern SAFE_IP_PATTERN = Pattern.compile("^[a-fA-F0-9:.]+$");

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> rateLimitScript;

    @SuppressWarnings("unchecked")
    public RateLimitAspect(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = new DefaultRedisScript<>();
        this.rateLimitScript.setScriptSource(
            new ResourceScriptSource(new ClassPathResource("scripts/sliding_window_rate_limit.lua")));
        this.rateLimitScript.setResultType(List.class);
    }

    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint joinPoint, RateLimit rateLimit) throws Throwable {
        String redisKey = buildKey(joinPoint, rateLimit);
        long now = System.currentTimeMillis();

        try {
            List<Long> result = redisTemplate.execute(
                rateLimitScript,
                Collections.singletonList(redisKey),
                String.valueOf(rateLimit.windowSeconds()),
                String.valueOf(rateLimit.permits()),
                String.valueOf(now));

            if (result != null && result.get(0) == 0L) {
                long retryAfter = result.get(2);
                setRetryAfterHeader(retryAfter);
                throw new BusinessException(ResultCode.TOO_MANY_REQUESTS,
                    "Too many requests, please try again after " + retryAfter + " seconds");
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Rate limit check failed, allowing request: key={}", redisKey, ex);
        }

        return joinPoint.proceed();
    }

    private String buildKey(ProceedingJoinPoint joinPoint, RateLimit rateLimit) {
        String suffix;
        if (!rateLimit.key().isEmpty()) {
            suffix = rateLimit.key();
        } else {
            MethodSignature signature = (MethodSignature) joinPoint.getSignature();
            suffix = signature.getDeclaringType().getSimpleName() + ":" + signature.getMethod().getName();
        }

        String userId;
        try {
            userId = String.valueOf(SecurityUtils.getCurrentUserId());
        } catch (Exception ex) {
            userId = resolveClientIp();
        }
        return KEY_PREFIX + suffix + ":" + userId;
    }

    private String resolveClientIp() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            HttpServletRequest request = servletAttrs.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String firstIp = forwarded.split(",")[0].trim();
                if (isValidIp(firstIp)) {
                    return firstIp;
                }
            }
            String realIp = request.getHeader("X-Real-IP");
            if (realIp != null && !realIp.isBlank()) {
                String trimmed = realIp.trim();
                if (isValidIp(trimmed)) {
                    return trimmed;
                }
            }
            String remoteAddr = request.getRemoteAddr();
            if (remoteAddr != null && !remoteAddr.isBlank() && isValidIp(remoteAddr)) {
                return remoteAddr;
            }
        }
        return "unknown";
    }

    private boolean isValidIp(String ip) {
        return ip != null && !ip.isBlank() && ip.length() <= 45 && SAFE_IP_PATTERN.matcher(ip).matches();
    }

    private void setRetryAfterHeader(long retryAfter) {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            HttpServletResponse response = servletAttrs.getResponse();
            if (response != null) {
                response.setHeader("Retry-After", String.valueOf(retryAfter));
            }
        }
    }
}
