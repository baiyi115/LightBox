package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteQueryRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class NoteCacheService {

    private static final Duration DEFAULT_TTL = Duration.ofMinutes(30);
    private static final double JITTER_RATIO = 0.2;
    private static final int PREFIX_EVICT_SCAN_COUNT = 500;

    /**
     * Sentinel stored for a {@code null} loader result so a "known absent" key is a cache
     * hit instead of falling through to the loader on every request (penetration guard).
     * Kept deliberately short-lived so a row created right after the miss is not shadowed
     * for the full {@link #DEFAULT_TTL}.
     */
    private static final String NULL_MARKER = "__LIGHTBOX_CACHE_NULL__";
    private static final Duration NULL_TTL = Duration.ofSeconds(60);

    private static final String NOTE_DETAIL_KEY = "lightbox:note:detail:";
    private static final String NOTE_LIST_KEY = "lightbox:note:list:";
    private static final String TAG_LIST_KEY = "lightbox:tag:list:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final LightboxMetrics metrics;
    private final boolean cacheEnabled;
    private final ConcurrentMap<String, ReentrantLock> keyLocks = new ConcurrentHashMap<>();

    @Autowired
    public NoteCacheService(StringRedisTemplate redisTemplate,
                            ObjectMapper objectMapper,
                            @Autowired(required = false) LightboxMetrics metrics,
                            @Value("${lightbox.cache.enabled:true}") boolean cacheEnabled) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
        this.cacheEnabled = cacheEnabled;
    }

    public NoteCacheService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this(redisTemplate, objectMapper, null, true);
    }

    public <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader, Duration ttl) {
        // The kill switch bypasses Redis AND the per-key singleflight lock: a
        // locked no-op cache would serialize same-key loads and measure lock
        // contention instead of the origin path. Used for A/B load testing
        // where every request must reach the database.
        if (!cacheEnabled) {
            return loader.get();
        }
        CacheLookup<T> hit = readCache(key, typeRef);
        if (hit.hit()) {
            return hit.value();
        }

        ReentrantLock lock = keyLocks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            CacheLookup<T> hitAfterLock = readCache(key, typeRef);
            if (hitAfterLock.hit()) {
                return hitAfterLock.value();
            }

            T value = loader.get();
            put(key, value, ttl);
            return value;
        } finally {
            lock.unlock();
            keyLocks.remove(key, lock);
        }
    }

    /**
     * Reads a value from Redis, distinguishing a genuine miss from a cached {@code null}
     * (the penetration-guard sentinel). Any Redis/deserialization error is treated as a
     * miss so the caller falls back to the loader.
     */
    private <T> CacheLookup<T> readCache(String key, TypeReference<T> typeRef) {
        String cacheTag = resolveCacheTag(key);
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached == null) {
                metrics.recordCacheMiss(cacheTag);
                return CacheLookup.miss();
            }
            metrics.recordCacheHit(cacheTag);
            if (NULL_MARKER.equals(cached)) {
                return CacheLookup.of(null);
            }
            if (StringUtils.hasText(cached)) {
                return CacheLookup.of(objectMapper.readValue(cached, typeRef));
            }
        } catch (Exception ex) {
            metrics.recordCacheMiss(cacheTag);
            log.warn("Cache read failed, key={}", key, ex);
        }
        return CacheLookup.miss();
    }

    private String resolveCacheTag(String key) {
        if (key == null) {
            return "default";
        }
        if (key.startsWith(NOTE_DETAIL_KEY)) {
            return "note_detail";
        }
        if (key.startsWith(NOTE_LIST_KEY)) {
            return "note_list";
        }
        if (key.startsWith(TAG_LIST_KEY)) {
            return "tag_list";
        }
        return "default";
    }

    public <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader) {
        return getOrLoad(key, typeRef, loader, DEFAULT_TTL);
    }

    public void put(String key, Object value, Duration ttl) {
        try {
            if (value == null) {
                // Cache a short-lived null marker to absorb repeated misses (penetration guard)
                // instead of serializing null to the string "null", which read paths mishandle.
                redisTemplate.opsForValue().set(key, NULL_MARKER, NULL_TTL);
                return;
            }
            String json = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(key, json, applyJitter(ttl));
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
            ScanOptions options = ScanOptions.scanOptions()
                .match(prefix + "*")
                .count(PREFIX_EVICT_SCAN_COUNT)
                .build();
            try (Cursor<String> cursor = redisTemplate.scan(options)) {
                List<String> batch = new ArrayList<>(PREFIX_EVICT_SCAN_COUNT);
                while (cursor.hasNext()) {
                    batch.add(cursor.next());
                    if (batch.size() >= PREFIX_EVICT_SCAN_COUNT) {
                        deleteBatch(batch);
                    }
                }
                deleteBatch(batch);
            }
        } catch (Exception ex) {
            log.warn("Cache evict by prefix failed, prefix={}", prefix, ex);
        }
    }

    private void deleteBatch(List<String> keys) {
        if (!keys.isEmpty()) {
            redisTemplate.delete(List.copyOf(keys));
            keys.clear();
        }
    }

    public static String noteDetailKey(Long userId, Long noteId) {
        return noteDetailPrefix(userId) + noteId;
    }

    public static String noteDetailPrefix(Long userId) {
        return NOTE_DETAIL_KEY + userId + ":";
    }

    public static String noteListKey(Long userId, String surface, NoteQueryRequest request) {
        return noteListPrefix(userId) + surface
            + ":page=" + request.getPageNum()
            + ":size=" + request.getPageSize()
            + ":folder=" + normalizePart(request.getFolderId())
            + ":tag=" + normalizePart(request.getTagId())
            + ":pinned=" + normalizePart(request.getPinned());
    }

    public static String noteListPrefix(Long userId) {
        return NOTE_LIST_KEY + userId + ":";
    }

    public static String tagListKey(Long userId) {
        return TAG_LIST_KEY + userId;
    }

    private static String normalizePart(Object value) {
        return value == null ? "all" : value.toString();
    }

    private Duration applyJitter(Duration baseTtl) {
        long baseMillis = baseTtl.toMillis();
        long jitter = (long) (baseMillis * JITTER_RATIO * (Math.random() * 2 - 1));
        return Duration.ofMillis(Math.max(baseMillis + jitter, 1000));
    }

    /** Result of a cache read: {@code hit} distinguishes a miss from a cached {@code null}. */
    private record CacheLookup<T>(boolean hit, T value) {
        static <T> CacheLookup<T> of(T value) {
            return new CacheLookup<>(true, value);
        }

        static <T> CacheLookup<T> miss() {
            return new CacheLookup<>(false, null);
        }
    }
}
