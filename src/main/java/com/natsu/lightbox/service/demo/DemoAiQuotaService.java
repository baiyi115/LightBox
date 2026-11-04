package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.vo.DemoQuotaResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

@Service
public class DemoAiQuotaService {

    private static final long CONFIG_ID = 1L;
    private static final DefaultRedisScript<Long> CONSUME_SCRIPT = new DefaultRedisScript<>(
            """
        local sessionUsed = tonumber(redis.call('GET', KEYS[1]) or '0')
        local dailyUsed = tonumber(redis.call('GET', KEYS[2]) or '0')
        if sessionUsed >= tonumber(ARGV[1]) then return -1 end
        if dailyUsed >= tonumber(ARGV[2]) then return -2 end
        sessionUsed = redis.call('INCR', KEYS[1])
        if sessionUsed == 1 then redis.call('EXPIRE', KEYS[1], ARGV[3]) end
        dailyUsed = redis.call('INCR', KEYS[2])
        if dailyUsed == 1 then redis.call('EXPIRE', KEYS[2], ARGV[4]) end
        return 1
        """,
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final DemoAccessPolicy accessPolicy;
    private final DemoConfigMapper demoConfigMapper;

    public DemoAiQuotaService(
            StringRedisTemplate redisTemplate, DemoAccessPolicy accessPolicy, DemoConfigMapper demoConfigMapper) {
        this.redisTemplate = redisTemplate;
        this.accessPolicy = accessPolicy;
        this.demoConfigMapper = demoConfigMapper;
    }

    public void consume() {
        if (SecurityUtils.getLoginUser().getAccountType() != UserAccountType.DEMO_SESSION) {
            return;
        }
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        DemoConfigEntity config = requireConfig();
        long sessionTtl = Math.max(
                1, Duration.between(LocalDateTime.now(), session.getExpiresAt()).toSeconds());
        long dailyTtl = secondsUntilTomorrow();
        Long result;
        try {
            result = redisTemplate.execute(
                    CONSUME_SCRIPT,
                    List.of(sessionKey(session.getId()), dailyKey()),
                    String.valueOf(session.getAiQuota() == null ? 0 : session.getAiQuota()),
                    String.valueOf(config.getDailyAiQuota() == null ? 0 : config.getDailyAiQuota()),
                    String.valueOf(sessionTtl),
                    String.valueOf(dailyTtl));
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Demo AI quota service is unavailable");
        }
        if (result == null) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Demo AI quota service is unavailable");
        }
        if (result == -1L) {
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "Demo AI quota has been exhausted");
        }
        if (result == -2L) {
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "Demo daily AI quota has been exhausted");
        }
    }

    public DemoQuotaResponse status() {
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        DemoConfigEntity config = requireConfig();
        int sessionUsed = readCount(sessionKey(session.getId()));
        int dailyUsed = readCount(dailyKey());
        int sessionLimit = session.getAiQuota() == null ? 0 : session.getAiQuota();
        int dailyLimit = config.getDailyAiQuota() == null ? 0 : config.getDailyAiQuota();
        return new DemoQuotaResponse(
                sessionLimit,
                sessionUsed,
                Math.max(0, sessionLimit - sessionUsed),
                dailyLimit,
                dailyUsed,
                Math.max(0, dailyLimit - dailyUsed));
    }

    public long dailyUsed() {
        return readCount(dailyKey());
    }

    private DemoConfigEntity requireConfig() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        return config;
    }

    private int readCount(String key) {
        String value = redisTemplate.opsForValue().get(key);
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private String sessionKey(String sessionId) {
        return "lightbox:demo:ai:session:" + sessionId;
    }

    private String dailyKey() {
        return "lightbox:demo:ai:day:" + LocalDate.now();
    }

    private long secondsUntilTomorrow() {
        ZoneId zone = ZoneId.systemDefault();
        return Math.max(
                1,
                Duration.between(
                                LocalDateTime.now(),
                                LocalDate.now(zone).plusDays(1).atStartOfDay())
                        .toSeconds());
    }
}
