package com.natsu.lightbox.service.search;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.AiSearchReferenceResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class NoteAiAnswerService {

    private static final int AI_REFERENCE_LIMIT = 5;
    private static final int AI_EXPANDED_KEYWORD_LIMIT = 3;
    private static final String AI_ASK_CACHE_KEY_PREFIX = "lightbox:ai-search:answer:";
    private static final String AI_SEARCH_TIMEOUT_MESSAGE = "AI search request timed out";

    private final ElasticsearchOperations elasticsearchOperations;
    private final AiClient aiClient;
    private final Executor aiTaskExecutor;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final AiProperties aiProperties;
    private final NoteMapper noteMapper;
    private final DemoAccessPolicy demoAccessPolicy;
    private final NoteSearchIndexOperations indexOperations;
    private final NoteSearchQuerySupport querySupport;
    private final ConcurrentMap<String, CompletableFuture<AiSearchAnswerResponse>> inFlightAskRequests =
        new ConcurrentHashMap<>();

    public NoteAiAnswerService(ElasticsearchOperations elasticsearchOperations,
                               AiClient aiClient,
                               @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                               StringRedisTemplate stringRedisTemplate,
                               ObjectMapper objectMapper,
                               AiProperties aiProperties,
                               NoteMapper noteMapper,
                               DemoAccessPolicy demoAccessPolicy,
                               NoteSearchIndexOperations indexOperations,
                               NoteSearchQuerySupport querySupport) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.aiClient = aiClient;
        this.aiTaskExecutor = aiTaskExecutor;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.aiProperties = aiProperties;
        this.noteMapper = noteMapper;
        this.demoAccessPolicy = demoAccessPolicy;
        this.indexOperations = indexOperations;
        this.querySupport = querySupport;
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

    public List<AiSearchReference> searchNotes(String query, Long userId) {
        return recallReferences(userId, query, AI_REFERENCE_LIMIT, demoAccessPolicy.isIsolatedWorkspace());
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
            indexOperations.ensureSearchAvailable();
        } catch (Exception ex) {
            log.warn("ES unavailable during AI recall, falling back to database LIKE search");
            return recallReferencesByDbLike(userId, keyword, limit);
        }

        NativeQuery query = querySupport.buildSearchQuery(keyword, userId, PageRequest.of(0, limit));
        try {
            SearchHits<NoteDocument> searchHits = elasticsearchOperations.search(query, NoteDocument.class);
            return searchHits.getSearchHits().stream()
                .map(querySupport::toAiReference)
                .toList();
        } catch (Exception ex) {
            log.warn("ES AI recall failed, falling back to database LIKE search", ex);
            return recallReferencesByDbLike(userId, keyword, limit);
        }
    }

    private List<AiSearchReference> recallReferencesByDbLike(Long userId, String keyword, int limit) {
        try {
            return noteMapper.searchByLike(userId, keyword, Math.min(limit, NoteKeywordSearcher.DB_LIKE_FALLBACK_MAX_PAGE_SIZE), 0)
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
        String version = indexOperations.getSearchCacheVersion(userId);
        String questionHash = DigestUtils.md5DigestAsHex(normalizedQuestion.getBytes(StandardCharsets.UTF_8));
        return AI_ASK_CACHE_KEY_PREFIX + userId + ":" + version + ":" + questionHash;
    }
}
