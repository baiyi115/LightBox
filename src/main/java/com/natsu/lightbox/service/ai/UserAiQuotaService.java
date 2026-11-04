package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.vo.UserAiQuotaResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class UserAiQuotaService {

    private static final String QUOTA_KEY_PREFIX = "lightbox:ai:user:day:";

    private static final DefaultRedisScript<Long> CONSUME_SCRIPT = new DefaultRedisScript<>(
            """
        local current = tonumber(redis.call('GET', KEYS[1]) or '0')
        local limit = tonumber(ARGV[1])
        if limit > 0 and current >= limit then
            return -1
        end
        current = redis.call('INCR', KEYS[1])
        if current == 1 then
            redis.call('EXPIRE', KEYS[1], ARGV[2])
        end
        return current
        """,
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AiConfigService aiConfigService;

    public UserAiQuotaService(StringRedisTemplate redisTemplate, AiConfigService aiConfigService) {
        this.redisTemplate = redisTemplate;
        this.aiConfigService = aiConfigService;
    }

    public void consume(Long userId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof LoginUser loginUser) {
            // Admin users bypass quota
            if (loginUser.getRole() == UserRole.ADMIN) {
                return;
            }
            // Demo sessions are managed by DemoAiQuotaService
            if (loginUser.getAccountType() == UserAccountType.DEMO_SESSION) {
                return;
            }
        }

        EffectiveAiConfig config = aiConfigService.getEffectiveConfig();
        int dailyQuota = config.getDailyFreeQuota();
        if (dailyQuota <= 0) {
            // <= 0 means unlimited quota
            return;
        }

        String key = quotaKey(userId);
        long ttlSeconds = secondsUntilTomorrow();
        Long result;
        try {
            result = redisTemplate.execute(
                    CONSUME_SCRIPT, List.of(key), String.valueOf(dailyQuota), String.valueOf(ttlSeconds));
        } catch (Exception ex) {
            log.warn("Redis quota check failed for userId={}, fail open", userId, ex);
            return;
        }

        if (result != null && result == -1L) {
            throw new BusinessException(
                    ResultCode.TOO_MANY_REQUESTS, String.format("今日免费 AI 调用额度已用尽（每日配额: %d 次）", dailyQuota));
        }
    }

    public UserAiQuotaResponse getQuota(Long userId) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        boolean isAdmin = false;
        if (auth != null && auth.getPrincipal() instanceof LoginUser loginUser) {
            isAdmin = loginUser.getRole() == UserRole.ADMIN;
        }

        EffectiveAiConfig config = aiConfigService.getEffectiveConfig();
        int dailyQuota = config.getDailyFreeQuota();
        int used = readCount(quotaKey(userId));

        if (isAdmin || dailyQuota <= 0) {
            return UserAiQuotaResponse.builder()
                    .dailyQuota(dailyQuota <= 0 ? 0 : dailyQuota)
                    .usedCount(used)
                    .remainingQuota(null)
                    .unlimited(true)
                    .build();
        }

        int remaining = Math.max(0, dailyQuota - used);
        return UserAiQuotaResponse.builder()
                .dailyQuota(dailyQuota)
                .usedCount(used)
                .remainingQuota(remaining)
                .unlimited(false)
                .build();
    }

    private int readCount(String key) {
        try {
            String value = redisTemplate.opsForValue().get(key);
            if (value == null || value.isBlank()) {
                return 0;
            }
            return Integer.parseInt(value);
        } catch (Exception ex) {
            return 0;
        }
    }

    private String quotaKey(Long userId) {
        return QUOTA_KEY_PREFIX + (userId == null ? "anon" : userId) + ":" + LocalDate.now();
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
