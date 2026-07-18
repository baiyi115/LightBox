package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.ResultCode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class NoteSearchIndexOperations {

    static final String SEARCH_VERSION_KEY_PREFIX = "lightbox:ai-search:version:";
    static final String SEARCH_UNAVAILABLE_MESSAGE = "Search is not enabled or Elasticsearch is unavailable";
    private static final long SEARCH_AVAILABLE_CACHE_MILLIS = 30_000L;
    private static final long SEARCH_UNAVAILABLE_CACHE_MILLIS = 10_000L;

    private final ElasticsearchOperations elasticsearchOperations;
    private final StringRedisTemplate stringRedisTemplate;
    private volatile boolean searchAvailable;
    private volatile long nextSearchAvailabilityCheckAt;

    public NoteSearchIndexOperations(ElasticsearchOperations elasticsearchOperations,
                                     StringRedisTemplate stringRedisTemplate) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public void sync(NoteDocument document) {
        if (document == null) {
            return;
        }
        try {
            elasticsearchOperations.save(document);
        } catch (Exception ex) {
            log.warn("Skip note index sync because Elasticsearch is unavailable, noteId={}", document.getNoteId(), ex);
        } finally {
            invalidateAiAnswerCaches(document.getUserId());
        }
    }

    public void syncBatch(List<NoteDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return;
        }
        Set<Long> userIds = new LinkedHashSet<>();
        for (NoteDocument document : documents) {
            if (document.getUserId() != null) {
                userIds.add(document.getUserId());
            }
        }
        try {
            elasticsearchOperations.save(documents);
        } catch (Exception ex) {
            log.warn("Skip batch note index sync because Elasticsearch is unavailable, size={}", documents.size(), ex);
        } finally {
            userIds.forEach(this::invalidateAiAnswerCaches);
        }
    }

    public void delete(Long noteId, Long userId) {
        try {
            elasticsearchOperations.delete(NoteSearchDocuments.documentId(noteId, userId), NoteDocument.class);
        } catch (Exception ex) {
            log.warn("Skip note index delete because Elasticsearch is unavailable, noteId={}", noteId, ex);
        } finally {
            invalidateAiAnswerCaches(userId);
        }
    }

    public void ensureSearchAvailable() {
        long now = System.currentTimeMillis();
        if (now < nextSearchAvailabilityCheckAt) {
            if (searchAvailable) {
                return;
            }
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, SEARCH_UNAVAILABLE_MESSAGE);
        }
        try {
            if (!elasticsearchOperations.indexOps(NoteDocument.class).exists()) {
                markSearchUnavailable(now);
                throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, SEARCH_UNAVAILABLE_MESSAGE);
            }
            searchAvailable = true;
            nextSearchAvailabilityCheckAt = now + SEARCH_AVAILABLE_CACHE_MILLIS;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            markSearchUnavailable(now);
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, SEARCH_UNAVAILABLE_MESSAGE);
        }
    }

    public void invalidateAiAnswerCaches(Long userId) {
        refreshSearchCacheVersion(userId);
    }

    public String getSearchCacheVersion(Long userId) {
        try {
            String version = stringRedisTemplate.opsForValue().get(buildSearchVersionKey(userId));
            return StringUtils.hasText(version) ? version : "0";
        } catch (Exception ex) {
            log.warn("Failed to read search cache version, userId={}", userId, ex);
            return "0";
        }
    }

    public Optional<String> getNoteContentById(Long noteId, Long userId) {
        NativeQuery q = new NativeQueryBuilder()
            .withQuery(bq -> bq.bool(b -> b
                .must(m -> m.term(t -> t.field("noteId").value(noteId)))
                .filter(f -> f.term(t -> t.field("userId").value(userId)))))
            .withMaxResults(1)
            .build();
        var indexCoords = elasticsearchOperations.getIndexCoordinatesFor(NoteDocument.class);
        SearchHits<NoteDocument> hits = elasticsearchOperations.search(
            q, NoteDocument.class, indexCoords);
        for (SearchHit<NoteDocument> hit : hits) {
            return Optional.ofNullable(hit.getContent().getContentPlain());
        }
        return Optional.empty();
    }

    private void refreshSearchCacheVersion(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            stringRedisTemplate.opsForValue().increment(buildSearchVersionKey(userId));
        } catch (Exception ex) {
            log.warn("Failed to refresh search cache version, userId={}", userId, ex);
        }
    }

    private String buildSearchVersionKey(Long userId) {
        return SEARCH_VERSION_KEY_PREFIX + userId;
    }

    private void markSearchUnavailable(long now) {
        searchAvailable = false;
        nextSearchAvailabilityCheckAt = now + SEARCH_UNAVAILABLE_CACHE_MILLIS;
    }
}
