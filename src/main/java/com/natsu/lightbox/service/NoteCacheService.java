package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Cache-Aside helper backed by Redis.
 * <p>
 * Features:
 * <ul>
 *   <li>Read: cache hit → return; miss → load from DB → populate cache</li>
 *   <li>Write: invalidate cache (caller updates DB first)</li>
 *   <li>Stampede protection: JVM-local mutex per key</li>
 *   <li>TTL jitter: ±20% random offset to prevent thundering herd</li>
 * </ul>
 */
@Slf4j
@Component
public class NoteCacheService {

    private static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
    private static final double JITTER_RATIO = 0.2;

    private static final String NOTE_DETAIL_KEY = "lightbox:note:detail:";
    private static final String NOTE_LIST_KEY = "lightbox:note:list:";
    private static final String TAG_LIST_KEY = "lightbox:tag:list:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ConcurrentMap<String, ReentrantLock> keyLocks = new ConcurrentHashMap<>();

    public NoteCacheService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * Get-or-load pattern with stampede protection.
     */
    public <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader, Duration ttl) {
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (StringUtils.hasText(cached)) {
                return objectMapper.readValue(cached, typeRef);
            }
        } catch (Exception ex) {
            log.warn("Cache read failed, key={}", key, ex);
        }

        ReentrantLock lock = keyLocks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            // Double-check after acquiring lock
            try {
                String cached = redisTemplate.opsForValue().get(key);
                if (StringUtils.hasText(cached)) {
                    return objectMapper.readValue(cached, typeRef);
                }
            } catch (Exception ex) {
                log.warn("Cache read failed (after lock), key={}", key, ex);
            }

            T value = loader.get();
            put(key, value, ttl);
            return value;
        } finally {
            lock.unlock();
            keyLocks.remove(key, lock);
        }
    }

    public <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader) {
        return getOrLoad(key, typeRef, loader, DEFAULT_TTL);
    }

    public void put(String key, Object value, Duration ttl) {
        try {
            String json = objectMapper.writeValueAsString(value);
            Duration jitteredTtl = applyJitter(ttl);
            redisTemplate.opsForValue().set(key, json, jitteredTtl);
        } catch (Exception ex) {
            log.warn("Cache write failed, key={}", key, ex);
        }
    }

    public void evict(String... keys) {
        try {
            for (String key : keys) {
                redisTemplate.delete(key);
            }
        } catch (Exception ex) {
            log.warn("Cache evict failed", ex);
        }
    }

    public void evictByPrefix(String prefix) {
        try {
            var keys = redisTemplate.keys(prefix + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        } catch (Exception ex) {
            log.warn("Cache evict by prefix failed, prefix={}", prefix, ex);
        }
    }

    // --- key builders ---

    public static String noteDetailKey(Long noteId) {
        return NOTE_DETAIL_KEY + noteId;
    }

    public static String noteListKey(Long userId) {
        return NOTE_LIST_KEY + userId;
    }

    public static String tagListKey(Long userId) {
        return TAG_LIST_KEY + userId;
    }

    // --- internal ---

    private Duration applyJitter(Duration baseTtl) {
        long baseMillis = baseTtl.toMillis();
        long jitter = (long) (baseMillis * JITTER_RATIO * (Math.random() * 2 - 1));
        return Duration.ofMillis(Math.max(baseMillis + jitter, 1000));
    }
}
