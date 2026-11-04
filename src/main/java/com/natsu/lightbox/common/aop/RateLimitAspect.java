package com.natsu.lightbox.common.aop;

import com.natsu.lightbox.common.ClientIpResolver;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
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

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<List> rateLimitScript;
    private final ClientIpResolver clientIpResolver;

    @SuppressWarnings("unchecked")
    public RateLimitAspect(StringRedisTemplate redisTemplate, ClientIpResolver clientIpResolver) {
        this.redisTemplate = redisTemplate;
        this.clientIpResolver = clientIpResolver;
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
                throw new BusinessException(
                        ResultCode.TOO_MANY_REQUESTS,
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
            suffix = signature.getDeclaringType().getSimpleName() + ":"
                    + signature.getMethod().getName();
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
            String resolved = clientIpResolver.resolve(request);
            if (resolved != null && !resolved.isBlank()) {
                return resolved;
            }
        }
        return "unknown";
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
