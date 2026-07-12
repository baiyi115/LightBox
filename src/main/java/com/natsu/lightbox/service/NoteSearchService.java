package com.natsu.lightbox.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.service.search.NoteSearchDocuments;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.AiSearchReferenceResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.query.HighlightQuery;
import org.springframework.data.elasticsearch.core.query.highlight.Highlight;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightField;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightFieldParameters;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.util.DigestUtils;

@Slf4j
@Service
public class NoteSearchService {

    private static final int AI_REFERENCE_LIMIT = 5;
    private static final int AI_EXPANDED_KEYWORD_LIMIT = 3;
    private static final String AI_ASK_CACHE_KEY_PREFIX = "lightbox:ai-search:answer:";
    private static final String SEARCH_VERSION_KEY_PREFIX = "lightbox:ai-search:version:";
    private static final String SEARCH_UNAVAILABLE_MESSAGE = "Search is not enabled or Elasticsearch is unavailable";
    private static final String AI_SEARCH_TIMEOUT_MESSAGE = "AI search request timed out";
    private static final long SEARCH_AVAILABLE_CACHE_MILLIS = 30_000L;
    private static final long SEARCH_UNAVAILABLE_CACHE_MILLIS = 10_000L;
    private static final int DB_LIKE_FALLBACK_MAX_PAGE_SIZE = 50;

    private final ElasticsearchOperations elasticsearchOperations;
    private final AiClient aiClient;
    private final Executor aiTaskExecutor;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final AiProperties aiProperties;
    private final NoteMapper noteMapper;
    private final DemoAccessPolicy demoAccessPolicy;
    private final ConcurrentMap<String, CompletableFuture<AiSearchAnswerResponse>> inFlightAskRequests =
        new ConcurrentHashMap<>();
    private volatile boolean searchAvailable;
    private volatile long nextSearchAvailabilityCheckAt;

    public NoteSearchService(ElasticsearchOperations elasticsearchOperations,
                             AiClient aiClient,
                             @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                             StringRedisTemplate stringRedisTemplate,
                             ObjectMapper objectMapper,
                             AiProperties aiProperties,
                             NoteMapper noteMapper,
                             DemoAccessPolicy demoAccessPolicy) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.aiClient = aiClient;
        this.aiTaskExecutor = aiTaskExecutor;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.aiProperties = aiProperties;
        this.noteMapper = noteMapper;
        this.demoAccessPolicy = demoAccessPolicy;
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

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        if (demoAccessPolicy.isIsolatedWorkspace()) {
            return searchByDbLike(request);
        }
        try {
            ensureSearchAvailable();
        } catch (Exception ex) {
            log.warn("ES is unavailable, falling back to database LIKE search");
            return searchByDbLike(request);
        }
        Long userId = SecurityUtils.getCurrentUserId();
        Pageable pageable = PageRequest.of(request.getPageNum() - 1, request.getPageSize());

        try {
            NativeQuery query = buildSearchQuery(request.getKeyword(), userId, pageable);
            SearchHits<NoteDocument> searchHits = elasticsearchOperations.search(query, NoteDocument.class);
            List<NoteSearchResponse> records = searchHits.getSearchHits().stream()
                .map(this::toResponse)
                .toList();

            return PageResponse.<NoteSearchResponse>builder()
                .pageNum(request.getPageNum())
                .pageSize(request.getPageSize())
                .total(searchHits.getTotalHits())
                .records(records)
                .build();
        } catch (Exception ex) {
            log.warn("ES search query failed, falling back to database LIKE search", ex);
            return searchByDbLike(request);
        }
    }

    private PageResponse<NoteSearchResponse> searchByDbLike(NoteSearchRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByLike(userId, request.getKeyword(), pageSize, offset);
        List<NoteSearchResponse> records = entities.stream()
            .map(e -> NoteSearchResponse.builder()
                .noteId(e.getId())
                .title(e.getTitle())
                .highlight(TextUtils.summarize(e.getContentPlain(), 120))
                .build())
            .toList();
        return PageResponse.<NoteSearchResponse>builder()
            .pageNum(request.getPageNum())
            .pageSize(pageSize)
            .total(noteMapper.countByLike(userId, request.getKeyword()))
            .records(records)
            .build();
    }

    public AiSearchAnswerResponse ask(AiSearchRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        boolean isolatedWorkspace = demoAccessPolicy.isIsolatedWorkspace();
        String cacheKey = buildAiAskCacheKey(userId, request.getQuestion());
        AiSearchAnswerResponse cached = getCachedAiAnswer(cacheKey);
        if (cached != null) {
            return cached;
        }
        CompletableFuture<AiSearchAnswerResponse> inFlight = inFlightAskRequests.get(cacheKey);
        if (inFlight == null) {
            CompletableFuture<AiSearchAnswerResponse> candidate = new CompletableFuture<>();
            CompletableFuture<AiSearchAnswerResponse> existing = inFlightAskRequests.putIfAbsent(cacheKey, candidate);
            if (existing == null) {
                inFlight = candidate;
                CompletableFuture<AiSearchAnswerResponse> registeredFuture = inFlight;
                registeredFuture.whenComplete((ignored, throwable) ->
                    inFlightAskRequests.remove(cacheKey, registeredFuture));
                aiTaskExecutor.execute(() -> completeAiAnswerFuture(
                    registeredFuture, request, userId, cacheKey, isolatedWorkspace));
            } else {
                inFlight = existing;
            }
        }
        try {
            return inFlight.join();
        } catch (CompletionException ex) {
            throw unwrapCompletionException(ex);
        }
    }

    private void completeAiAnswerFuture(CompletableFuture<AiSearchAnswerResponse> future,
                                        AiSearchRequest request,
                                        Long userId,
                                        String cacheKey,
                                        boolean isolatedWorkspace) {
        try {
            future.complete(generateAiAnswer(request, userId, cacheKey, isolatedWorkspace));
        } catch (Throwable throwable) {
            future.completeExceptionally(throwable);
        }
    }

    private AiSearchAnswerResponse generateAiAnswer(AiSearchRequest request,
                                                    Long userId,
                                                    String cacheKey,
                                                    boolean isolatedWorkspace) {
        AiSearchAnswerResponse cached = getCachedAiAnswer(cacheKey);
        if (cached != null) {
            return cached;
        }
        CompletableFuture<List<AiSearchReference>> directRecallFuture = safeSupplyAsync("direct recall",
            () -> recallReferences(userId, request.getQuestion(), AI_REFERENCE_LIMIT, isolatedWorkspace), List.of());
        CompletableFuture<List<String>> expandedKeywordsFuture = safeSupplyAsync("keyword expansion",
            () -> aiClient.expandSearchKeywords(request.getQuestion()), List.of());
        CompletableFuture<List<String>> topicKeywordsFuture = safeSupplyAsync("topic extraction",
            () -> aiClient.extractSearchTopics(request.getQuestion()), List.of());
        CompletableFuture<List<AiSearchReference>> expandedRecallFuture = withFallback(withTimeout(expandedKeywordsFuture
            .thenCombine(topicKeywordsFuture, this::mergeKeywords)
            .thenApplyAsync(keywords -> recallExpandedReferences(
                userId, request.getQuestion(), keywords, isolatedWorkspace), aiTaskExecutor)),
            "expanded recall", List.of());

        List<AiSearchReference> references;
        try {
            references = directRecallFuture
                .thenCombine(expandedRecallFuture, this::mergeReferences)
                .join();
        } catch (CompletionException ex) {
            throw unwrapCompletionException(ex);
        }
        if (references.isEmpty()) {
            throw new BusinessException(ResultCode.NOT_FOUND, "No related notes found");
        }

        String answer = aiClient.answerQuestion(request.getQuestion(), references);
        List<AiSearchReferenceResponse> responseReferences = new ArrayList<>();
        for (int i = 0; i < references.size(); i++) {
            AiSearchReference reference = references.get(i);
            responseReferences.add(AiSearchReferenceResponse.builder()
                .index(i + 1)
                .noteId(reference.noteId())
                .title(reference.title())
                .excerpt(reference.excerpt())
                .build());
        }

        AiSearchAnswerResponse response = AiSearchAnswerResponse.builder()
            .question(request.getQuestion())
            .answer(answer)
            .references(responseReferences)
            .build();
        cacheAiAnswer(cacheKey, response);
        return response;
    }

    private List<AiSearchReference> recallExpandedReferences(Long userId,
                                                             String question,
                                                             List<String> keywords,
                                                             boolean isolatedWorkspace) {
        if (keywords.isEmpty()) {
            return List.of();
        }

        Map<Long, AiSearchReference> merged = new LinkedHashMap<>();
        for (String keyword : keywords) {
            if (merged.size() >= AI_REFERENCE_LIMIT) {
                break;
            }
            if (!StringUtils.hasText(keyword) || question.equalsIgnoreCase(keyword.trim())) {
                continue;
            }
            addReferences(merged, recallReferences(
                userId, keyword, AI_EXPANDED_KEYWORD_LIMIT, isolatedWorkspace));
        }
        return new ArrayList<>(merged.values());
    }

    private List<String> mergeKeywords(List<String> expandedKeywords, List<String> topicKeywords) {
        Set<String> merged = new LinkedHashSet<>();
        addKeywords(merged, expandedKeywords);
        addKeywords(merged, topicKeywords);
        return new ArrayList<>(merged);
    }

    private List<AiSearchReference> recallReferences(Long userId,
                                                     String keyword,
                                                     int limit,
                                                     boolean isolatedWorkspace) {
        if (!StringUtils.hasText(keyword)) {
            return List.of();
        }
        if (isolatedWorkspace) {
            return recallReferencesByDbLike(userId, keyword, limit);
        }
        try {
            ensureSearchAvailable();
        } catch (Exception ex) {
            log.warn("ES unavailable during AI recall, falling back to database LIKE search");
            return recallReferencesByDbLike(userId, keyword, limit);
        }

        NativeQuery query = buildSearchQuery(keyword, userId, PageRequest.of(0, limit));
        try {
            SearchHits<NoteDocument> searchHits = elasticsearchOperations.search(query, NoteDocument.class);
            return searchHits.getSearchHits().stream()
                .map(this::toAiReference)
                .toList();
        } catch (Exception ex) {
            log.warn("ES AI recall failed, falling back to database LIKE search", ex);
            return recallReferencesByDbLike(userId, keyword, limit);
        }
    }

    private List<AiSearchReference> recallReferencesByDbLike(Long userId, String keyword, int limit) {
        try {
            return noteMapper.searchByLike(userId, keyword, Math.min(limit, DB_LIKE_FALLBACK_MAX_PAGE_SIZE), 0)
                .stream()
                .map(note -> new AiSearchReference(note.getId(), note.getTitle(), TextUtils.summarize(note.getContentPlain(), 200)))
                .toList();
        } catch (Exception ex) {
            log.warn("DB LIKE AI recall failed", ex);
            return List.of();
        }
    }

    private List<AiSearchReference> mergeReferences(List<AiSearchReference> directReferences,
                                                    List<AiSearchReference> expandedReferences) {
        Map<Long, AiSearchReference> merged = new LinkedHashMap<>();
        addReferences(merged, directReferences);
        addReferences(merged, expandedReferences);
        return new ArrayList<>(merged.values());
    }

    private void addReferences(Map<Long, AiSearchReference> target, List<AiSearchReference> references) {
        for (AiSearchReference reference : references) {
            if (target.size() >= AI_REFERENCE_LIMIT) {
                return;
            }
            target.putIfAbsent(reference.noteId(), reference);
        }
    }

    private NativeQuery buildSearchQuery(String keyword, Long userId, Pageable pageable) {
        return new NativeQueryBuilder()
            .withQuery(q -> q.functionScore(fs -> fs
                .query(fq -> fq.bool(b -> b
                    .must(m -> m.multiMatch(mm -> mm
                        .query(keyword)
                        .fields("title^3", "content_plain")))
                    .filter(f -> f.term(t -> t.field("userId").value(userId)))))
                .functions(
                    co.elastic.clients.elasticsearch._types.query_dsl.FunctionScore.of(fn -> fn
                        .filter(ff -> ff.term(t -> t.field("is_pinned").value(true)))
                        .weight(1.5)))

                .scoreMode(co.elastic.clients.elasticsearch._types.query_dsl.FunctionScoreMode.Sum)
                .boostMode(co.elastic.clients.elasticsearch._types.query_dsl.FunctionBoostMode.Multiply)))
            .withPageable(pageable)
            .withHighlightQuery(buildHighlightQuery())
            .build();
    }

    private HighlightQuery buildHighlightQuery() {
        HighlightFieldParameters parameters = HighlightFieldParameters.builder()
            .withPreTags("<em>")
            .withPostTags("</em>")
            .withNumberOfFragments(1)
            .withFragmentSize(120)
            .build();
        Highlight highlight = new Highlight(List.of(
            new HighlightField("title", parameters),
            new HighlightField("content_plain", parameters)
        ));
        return new HighlightQuery(highlight, NoteDocument.class);
    }

    private NoteSearchResponse toResponse(SearchHit<NoteDocument> hit) {
        NoteDocument document = hit.getContent();
        List<String> titleHighlights = hit.getHighlightField("title");
        List<String> contentHighlights = hit.getHighlightField("content_plain");
        String title = titleHighlights != null && !titleHighlights.isEmpty()
            ? titleHighlights.get(0)
            : document.getTitle();
        String highlight = contentHighlights != null && !contentHighlights.isEmpty()
            ? contentHighlights.get(0)
            : document.getContentPlain();

        return NoteSearchResponse.builder()
            .noteId(document.getNoteId())
            .title(title)
            .highlight(highlight)
            .build();
    }

    private AiSearchReference toAiReference(SearchHit<NoteDocument> hit) {
        NoteDocument document = hit.getContent();
        List<String> contentHighlights = hit.getHighlightField("content_plain");
        String excerpt = contentHighlights != null && !contentHighlights.isEmpty()
            ? stripHighlightTags(contentHighlights.get(0))
            : TextUtils.summarize(document.getContentPlain(), 160);

        return new AiSearchReference(
            document.getNoteId(),
            document.getTitle(),
            excerpt
        );
    }

    private String stripHighlightTags(String value) {
        return value.replace("<em>", "").replace("</em>", "");
    }

    private void addKeywords(Set<String> target, List<String> keywords) {
        if (keywords == null) {
            return;
        }
        for (String keyword : keywords) {
            if (!StringUtils.hasText(keyword)) {
                continue;
            }
            target.add(keyword.trim());
            if (target.size() >= AI_REFERENCE_LIMIT) {
                return;
            }
        }
    }

    private <T> CompletableFuture<T> withTimeout(CompletableFuture<T> future) {
        return future.orTimeout(aiProperties.getTaskTimeout().toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private <T> CompletableFuture<T> safeSupplyAsync(String step, Supplier<T> supplier, T fallback) {
        return withFallback(withTimeout(CompletableFuture.supplyAsync(supplier, aiTaskExecutor)), step, fallback);
    }

    private <T> CompletableFuture<T> withFallback(CompletableFuture<T> future, String step, T fallback) {
        return future.exceptionally(ex -> {
            log.warn("AI search {} failed, using fallback", step, ex);
            return fallback;
        });
    }

    private RuntimeException unwrapCompletionException(CompletionException ex) {
        if (ex.getCause() instanceof BusinessException businessException) {
            throw businessException;
        }
        if (ex.getCause() instanceof TimeoutException) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, AI_SEARCH_TIMEOUT_MESSAGE);
        }
        throw ex;
    }

    private boolean isAiEnabled() {
        return aiProperties.isEnabled();
    }

    private AiSearchAnswerResponse getCachedAiAnswer(String cacheKey) {
        try {
            String cachedValue = stringRedisTemplate.opsForValue().get(cacheKey);
            if (!StringUtils.hasText(cachedValue)) {
                return null;
            }
            return objectMapper.readValue(cachedValue, AiSearchAnswerResponse.class);
        } catch (Exception ex) {
            log.warn("Failed to read AI search cache, key={}", cacheKey, ex);
            return null;
        }
    }

    private void cacheAiAnswer(String cacheKey, AiSearchAnswerResponse response) {
        try {
            String payload = objectMapper.writeValueAsString(response);
            stringRedisTemplate.opsForValue()
                .set(cacheKey, payload, aiProperties.getAnswerCacheTtl());
        } catch (Exception ex) {
            log.warn("Failed to write AI search cache, key={}", cacheKey, ex);
        }
    }

    private String buildAiAskCacheKey(Long userId, String question) {
        String normalizedQuestion = question == null ? "" : question.trim().replaceAll("\\s+", " ");
        String version = getSearchCacheVersion(userId);
        String questionHash = DigestUtils.md5DigestAsHex(normalizedQuestion.getBytes(StandardCharsets.UTF_8));
        return AI_ASK_CACHE_KEY_PREFIX + userId + ":" + version + ":" + questionHash;
    }

    private String getSearchCacheVersion(Long userId) {
        try {
            String version = stringRedisTemplate.opsForValue().get(buildSearchVersionKey(userId));
            return StringUtils.hasText(version) ? version : "0";
        } catch (Exception ex) {
            log.warn("Failed to read search cache version, userId={}", userId, ex);
            return "0";
        }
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

    private void invalidateAiAnswerCaches(Long userId) {
        refreshSearchCacheVersion(userId);
    }

    private String buildSearchVersionKey(Long userId) {
        return SEARCH_VERSION_KEY_PREFIX + userId;
    }

    private void ensureSearchAvailable() {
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

    private void markSearchUnavailable(long now) {
        searchAvailable = false;
        nextSearchAvailabilityCheckAt = now + SEARCH_UNAVAILABLE_CACHE_MILLIS;
    }

    public List<AiSearchReference> searchNotes(String query, Long userId) {
        return recallReferences(userId, query, AI_REFERENCE_LIMIT, demoAccessPolicy.isIsolatedWorkspace());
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

}
