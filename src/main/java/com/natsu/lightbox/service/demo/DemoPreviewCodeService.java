package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.vo.DemoPreviewCodeResponse;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class DemoPreviewCodeService {

    private static final Duration CODE_TTL = Duration.ofMinutes(5);
    private static final String KEY_PREFIX = "lightbox:demo:preview:";
    /** GET+DEL for Redis before 6.2 (GETDEL not available). */
    private static final DefaultRedisScript<String> GET_AND_DELETE = new DefaultRedisScript<>("""
            local v = redis.call('GET', KEYS[1])
            if v then
              redis.call('DEL', KEYS[1])
            end
            return v
            """, String.class);

    private final StringRedisTemplate redisTemplate;
    private final DemoSessionService demoSessionService;

    public DemoPreviewCodeService(StringRedisTemplate redisTemplate,
                                  DemoSessionService demoSessionService) {
        this.redisTemplate = redisTemplate;
        this.demoSessionService = demoSessionService;
    }

    public DemoPreviewCodeResponse create(Long actorUserId) {
        if (actorUserId == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Authentication required");
        }
        String code = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(KEY_PREFIX + code, String.valueOf(actorUserId), CODE_TTL);
        return new DemoPreviewCodeResponse(code, LocalDateTime.now().plus(CODE_TTL));
    }

    public DemoSessionResponse exchange(String code, String clientIp) {
        if (!StringUtils.hasText(code)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview code is invalid or expired");
        }
        String actor = redisTemplate.execute(
            GET_AND_DELETE, Collections.singletonList(KEY_PREFIX + code.trim()));
        if (actor == null || actor.isBlank()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview code is invalid or expired");
        }
        return demoSessionService.createPreviewSession(Long.valueOf(actor), clientIp);
    }
}
