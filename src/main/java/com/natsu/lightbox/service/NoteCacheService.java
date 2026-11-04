package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteQueryRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Caches note list pages per user. Every key embeds the user's list version, so
 * invalidation is one INCR instead of a SCAN over the whole keyspace on each
 * autosave; pages written under an older version are never read again and
 * expire on their TTL.
 */
@Slf4j
@Component
public class NoteCacheService {

    private static final Duration LIST_TTL = Duration.ofMinutes(30);
    private static final double JITTER_RATIO = 0.2;
    private static final int PREFIX_EVICT_SCAN_COUNT = 500;
    private static final String CACHE_TAG = "note_list";
    private static final String NOTE_LIST_KEY = "lightbox:note:list:";
    private static final String NOTE_LIST_VERSION_KEY = "lightbox:note:list-version:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AfterCommitExecutor afterCommitExecutor;
    private final LightboxMetrics metrics;
    private final boolean cacheEnabled;
    private final ConcurrentMap<String, ReentrantLock> keyLocks = new ConcurrentHashMap<>();

    public NoteCacheService(StringRedisTemplate redisTemplate,
                            ObjectMapper objectMapper,
                            AfterCommitExecutor afterCommitExecutor,
                            LightboxMetrics metrics,
                            @Value("${lightbox.cache.enabled:true}") boolean cacheEnabled) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.afterCommitExecutor = afterCommitExecutor;
        this.metrics = metrics;
        this.cacheEnabled = cacheEnabled;
    }

    /**
     * Returns a cached list page, loading it on a miss. Concurrent misses on the
     * same key share one load (singleflight); Redis failures fall back to the loader.
     */
    public <T> T getOrLoadNoteList(Long userId, String surface, NoteQueryRequest request,
                                   TypeReference<T> typeRef, Supplier<T> loader) {
        // The kill switch bypasses Redis AND the singleflight lock: a locked
        // no-op cache would serialize same-key loads and measure lock
        // contention instead of the origin path (used for A/B load tests).
        if (!cacheEnabled) {
            return loader.get();
        }
        String key;
        try {
            key = noteListKey(userId, readListVersion(userId), surface, request);
        } catch (Exception ex) {
            log.warn("Cache version read failed, userId={}", userId, ex);
            return loader.get();
        }
        T hit = read(key, typeRef);
        if (hit != null) {
            return hit;
        }
        ReentrantLock lock = keyLocks.computeIfAbsent(key, k -> new ReentrantLock());
        lock.lock();
        try {
            T hitAfterLock = read(key, typeRef);
            if (hitAfterLock != null) {
                return hitAfterLock;
            }
            T value = loader.get();
            write(key, value);
            return value;
        } finally {
            lock.unlock();
            keyLocks.remove(key, lock);
        }
    }

    /**
     * Invalidates every cached list page of the user once the current transaction
     * commits. Bumping before commit would let a concurrent reader cache the
     * pre-commit rows under the new version.
     */
    public void evictNoteLists(Long userId) {
        afterCommitExecutor.execute("cache-evict-note-list",
            () -> redisTemplate.opsForValue().increment(NOTE_LIST_VERSION_KEY + userId));
    }

    public void evict(String... keys) {
        try {
            redisTemplate.delete(List.of(keys));
        } catch (Exception ex) {
            log.warn("Cache evict failed", ex);
        }
    }

    /** Full keyspace SCAN: only for rare whole-workspace cleanup, never on a hot path. */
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

    static String noteListKey(Long userId, String version, String surface, NoteQueryRequest request) {
        return NOTE_LIST_KEY + userId + ":v" + version + ":" + surface
            + ":page=" + request.getPageNum()
            + ":size=" + request.getPageSize()
            + ":folder=" + normalizePart(request.getFolderId())
            + ":tag=" + normalizePart(request.getTagId())
            + ":pinned=" + normalizePart(request.getPinned());
    }

    private String readListVersion(Long userId) {
        String version = redisTemplate.opsForValue().get(NOTE_LIST_VERSION_KEY + userId);
        return version == null ? "0" : version;
    }

    private <T> T read(String key, TypeReference<T> typeRef) {
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                metrics.recordCacheHit(CACHE_TAG);
                return objectMapper.readValue(cached, typeRef);
            }
        } catch (Exception ex) {
            log.warn("Cache read failed, key={}", key, ex);
        }
        metrics.recordCacheMiss(CACHE_TAG);
        return null;
    }

    private void write(String key, Object value) {
        if (value == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), jitter(LIST_TTL));
        } catch (Exception ex) {
            log.warn("Cache write failed, key={}", key, ex);
        }
    }

    private void deleteBatch(List<String> keys) {
        if (!keys.isEmpty()) {
            redisTemplate.delete(List.copyOf(keys));
            keys.clear();
        }
    }

    private static String normalizePart(Object value) {
        return value == null ? "all" : value.toString();
    }

    /** Spreads expiry so pages cached together do not all miss at once. */
    private static Duration jitter(Duration baseTtl) {
        long baseMillis = baseTtl.toMillis();
        long offset = (long) (baseMillis * JITTER_RATIO * ThreadLocalRandom.current().nextDouble(-1, 1));
        return Duration.ofMillis(baseMillis + offset);
    }
}
