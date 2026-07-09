package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.NoteQueryRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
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
}
