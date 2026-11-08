package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteQueryRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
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
    // Shorter than a list page: result sets are keyword-specific, so most entries
    // are never read twice and the TTL is what bounds the keyspace.
    private static final Duration SEARCH_TTL = Duration.ofMinutes(3);
    private static final double JITTER_RATIO = 0.2;
    private static final int PREFIX_EVICT_SCAN_COUNT = 500;
    private static final String CACHE_TAG = "note_list";
    private static final String TREE_CACHE_TAG = "note_tree";
    private static final String SEARCH_CACHE_TAG = "note_search";
    private static final String NOTE_LIST_KEY = "lightbox:note:list:";
    /**
     * The tree is stored as the finished response body, not as a bound object,
     * so the key is distinct from the earlier object-form entry: a value written
     * before this change would be served without its {@code ApiResponse} wrapper.
     * The old keys expire on their TTL.
     */
    private static final String NOTE_TREE_KEY = "lightbox:note:tree-json:";

    private static final String SEARCH_KEY = "lightbox:search:notes:";
    private static final String NOTE_LIST_VERSION_KEY = "lightbox:note:list-version:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AfterCommitExecutor afterCommitExecutor;
    private final LightboxMetrics metrics;
    private final boolean cacheEnabled;
    /**
     * Fixed stripes rather than a map keyed by cache key. Removing a map entry
     * after unlock can hand a waiter the old lock while a third thread creates a
     * fresh one, letting two loaders run for the same key; stripes have no
     * removal, and their size does not grow with user-controlled keys (search
     * keywords, page numbers).
     */
    private static final int LOCK_STRIPES = 256;

    private final ReentrantLock[] keyLocks = createLocks();

    private static ReentrantLock[] createLocks() {
        ReentrantLock[] locks = new ReentrantLock[LOCK_STRIPES];
        for (int i = 0; i < LOCK_STRIPES; i++) {
            locks[i] = new ReentrantLock();
        }
        return locks;
    }

    public NoteCacheService(
            StringRedisTemplate redisTemplate,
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
    public <T> T getOrLoadNoteList(
            Long userId, String surface, NoteQueryRequest request, TypeReference<T> typeRef, Supplier<T> loader) {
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
        return getOrLoad(key, typeRef, loader, CACHE_TAG);
    }

    /**
     * Returns the page tree body, exactly as the endpoint sends it, from cache.
     * The tree is the largest read the workspace issues (one row per note), and
     * the object form cost far more than the Redis read: a 2000-node payload had
     * to be parsed into nodes and serialized straight back on every hit. Storing
     * the finished JSON makes a hit one GET plus a copy into the response.
     *
     * <p>It shares the list version key: renames, moves, creates and deletes all
     * bump it, and a content-only autosave merely re-caches an identical tree.
     */
    public String getOrLoadNoteTreeJson(Long userId, Supplier<String> loader) {
        if (!cacheEnabled) {
            return loader.get();
        }
        String key;
        try {
            key = NOTE_TREE_KEY + userId + ":v" + readListVersion(userId);
        } catch (Exception ex) {
            log.warn("Cache version read failed, userId={}", userId, ex);
            return loader.get();
        }
        String hit = readRaw(key, TREE_CACHE_TAG);
        if (hit != null) {
            return hit;
        }
        ReentrantLock lock = keyLocks[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            String hitAfterLock = readRaw(key, TREE_CACHE_TAG);
            if (hitAfterLock != null) {
                return hitAfterLock;
            }
            String value = loader.get();
            writeRaw(key, value, LIST_TTL);
            return value;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Caches one search result page for the workspace version. The search box
     * re-issues the same keyword while its results are read, and a pager comes
     * back to a page it already fetched; the version key makes any note write
     * invalidate every cached result instead of leaving stale hits behind.
     */
    public <T> T getOrLoadNoteSearch(
            Long userId,
            String keyword,
            int pageNum,
            int pageSize,
            boolean includeTotal,
            TypeReference<T> typeRef,
            Supplier<T> loader) {
        if (!cacheEnabled) {
            return loader.get();
        }
        String key;
        try {
            key = SEARCH_KEY + userId + ":v" + readListVersion(userId)
                    + ":page=" + pageNum
                    + ":size=" + pageSize
                    + ":total=" + includeTotal
                    + ":q=" + keywordDigest(keyword);
        } catch (Exception ex) {
            log.warn("Cache version read failed, userId={}", userId, ex);
            return loader.get();
        }
        return getOrLoad(key, typeRef, loader, SEARCH_CACHE_TAG, SEARCH_TTL);
    }

    /** Singleflight on one cache key: concurrent misses share a single loader run. */
    private <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader, String tag) {
        return getOrLoad(key, typeRef, loader, tag, LIST_TTL);
    }

    private <T> T getOrLoad(String key, TypeReference<T> typeRef, Supplier<T> loader, String tag, Duration ttl) {
        T hit = read(key, typeRef, tag);
        if (hit != null) {
            return hit;
        }
        ReentrantLock lock = keyLocks[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
        lock.lock();
        try {
            T hitAfterLock = read(key, typeRef, tag);
            if (hitAfterLock != null) {
                return hitAfterLock;
            }
            T value = loader.get();
            write(key, value, ttl);
            return value;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Invalidates every cached list page of the user once the current transaction
     * commits. Bumping before commit would let a concurrent reader cache the
     * pre-commit rows under the new version.
     */
    public void evictNoteLists(Long userId) {
        afterCommitExecutor.execute(
                "cache-evict-note-list", () -> redisTemplate.opsForValue().increment(NOTE_LIST_VERSION_KEY + userId));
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
                + ":tag=" + normalizePart(request.getTagId())
                + ":pinned=" + normalizePart(request.getPinned());
    }

    private String readListVersion(Long userId) {
        String version = redisTemplate.opsForValue().get(NOTE_LIST_VERSION_KEY + userId);
        return version == null ? "0" : version;
    }

    /**
     * Current stamp for everything that changes with the workspace's structure.
     * Exposed so the page tree can advertise it as an ETag: an unchanged tree
     * then costs a 304 instead of re-serializing one row per note. Returns null
     * when Redis is unreachable, which callers must treat as "serve it fresh".
     */
    public String currentListVersion(Long userId) {
        try {
            return readListVersion(userId);
        } catch (Exception ex) {
            log.warn("Cache version read failed, userId={}", userId, ex);
            return null;
        }
    }

    private <T> T read(String key, TypeReference<T> typeRef, String tag) {
        String cached = readRaw(key, tag);
        if (cached == null) {
            return null;
        }
        try {
            return objectMapper.readValue(cached, typeRef);
        } catch (Exception ex) {
            // A value this JVM cannot parse is as good as absent; the loader
            // overwrites it below.
            log.warn("Cache parse failed, key={}", key, ex);
            return null;
        }
    }

    /** Reads an entry whose stored text is already what the caller wants to return. */
    private String readRaw(String key, String tag) {
        try {
            String cached = redisTemplate.opsForValue().get(key);
            if (cached != null) {
                metrics.recordCacheHit(tag);
                return cached;
            }
        } catch (Exception ex) {
            log.warn("Cache read failed, key={}", key, ex);
        }
        metrics.recordCacheMiss(tag);
        return null;
    }

    private void write(String key, Object value) {
        write(key, value, LIST_TTL);
    }

    private void write(String key, Object value, Duration ttl) {
        if (value == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), jitter(ttl));
        } catch (Exception ex) {
            log.warn("Cache write failed, key={}", key, ex);
        }
    }

    /** Stores text that is already serialized, so a write costs no conversion either. */
    private void writeRaw(String key, String json, Duration ttl) {
        if (json == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, json, jitter(ttl));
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

    /**
     * Keywords go into the key as a digest: they are user input of unbounded
     * length (with newlines and separators) and the key only needs to tell two
     * queries apart.
     */
    private static String keywordDigest(String keyword) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(keyword == null ? new byte[0] : keyword.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    /** Spreads expiry so pages cached together do not all miss at once. */
    private static Duration jitter(Duration baseTtl) {
        long baseMillis = baseTtl.toMillis();
        long offset =
                (long) (baseMillis * JITTER_RATIO * ThreadLocalRandom.current().nextDouble(-1, 1));
        return Duration.ofMillis(baseMillis + offset);
    }
}
