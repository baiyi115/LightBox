package com.natsu.lightbox.service.search;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class AiSearchCacheService {

    static final String SEARCH_VERSION_KEY_PREFIX = "lightbox:ai-search:version:";

    private final StringRedisTemplate stringRedisTemplate;

    public AiSearchCacheService(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public String getSearchCacheVersion(Long userId) {
        try {
            String version = stringRedisTemplate.opsForValue()
                .get(buildSearchVersionKey(userId));
            return StringUtils.hasText(version) ? version : "0";
        } catch (Exception ex) {
            log.warn("Failed to read AI search cache version, userId={}", userId, ex);
            return "0";
        }
    }

    public void invalidateAiAnswerCaches(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            stringRedisTemplate.opsForValue().increment(buildSearchVersionKey(userId));
        } catch (Exception ex) {
            log.warn("Failed to invalidate AI answer caches, userId={}", userId, ex);
        }
    }

    private String buildSearchVersionKey(Long userId) {
        return SEARCH_VERSION_KEY_PREFIX + userId;
    }
}
