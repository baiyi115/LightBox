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
import com.natsu.lightbox.service.search.vector.VectorSearchResult;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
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

    private final AiClient aiClient;
    private final Executor aiTaskExecutor;
    private Executor answerExecutor;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final AiProperties aiProperties;
    private final NoteMapper noteMapper;
    private final DemoAccessPolicy demoAccessPolicy;
    private final AiSearchCacheService aiSearchCacheService;
    private final VectorSearchService vectorSearchService;
    private final ConcurrentMap<String, CompletableFuture<AiSearchAnswerResponse>> inFlightAskRequests =
        new ConcurrentHashMap<>();

    public NoteAiAnswerService(AiClient aiClient,
                               @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                               StringRedisTemplate stringRedisTemplate,
                               ObjectMapper objectMapper,
                               AiProperties aiProperties,
                               NoteMapper noteMapper,
                               DemoAccessPolicy demoAccessPolicy,
                               AiSearchCacheService aiSearchCacheService) {
        this(aiClient, aiTaskExecutor, stringRedisTemplate, objectMapper, aiProperties,
            noteMapper, demoAccessPolicy, aiSearchCacheService, null);
    }

    public NoteAiAnswerService(AiClient aiClient,
                               @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                               StringRedisTemplate stringRedisTemplate,
                               ObjectMapper objectMapper,
                               AiProperties aiProperties,
                               NoteMapper noteMapper,
                               DemoAccessPolicy demoAccessPolicy,
                               AiSearchCacheService aiSearchCacheService,
                               @Autowired(required = false) VectorSearchService vectorSearchService) {
        this.aiClient = aiClient;
        this.aiTaskExecutor = aiTaskExecutor;
        this.answerExecutor = aiTaskExecutor;
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.aiProperties = aiProperties;
        this.noteMapper = noteMapper;
        this.demoAccessPolicy = demoAccessPolicy;
        this.aiSearchCacheService = aiSearchCacheService;
        this.vectorSearchService = vectorSearchService;
    }

    @Autowired
    public NoteAiAnswerService(AiClient aiClient, @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
            StringRedisTemplate redis, ObjectMapper mapper, AiProperties properties, NoteMapper notes,
            DemoAccessPolicy policy, AiSearchCacheService cache,
            @Autowired(required = false) VectorSearchService vectors,
            @Qualifier("aiAnswerExecutor") Executor answerExecutor) {
        this(aiClient, aiTaskExecutor, redis, mapper, properties, notes, policy, cache, vectors);
        this.answerExecutor = answerExecutor;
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
                registeredFuture.orTimeout(Math.max(1000L, aiProperties.getReadTimeout().toMillis()
                    + aiProperties.getTaskTimeout().toMillis() * 2), java.util.concurrent.TimeUnit.MILLISECONDS);
                try {
                    answerExecutor.execute(() -> completeAiAnswerFuture(
                        registeredFuture, request, userId, cacheKey, isolatedWorkspace));
                } catch (java.util.concurrent.RejectedExecutionException ex) {
                    registeredFuture.completeExceptionally(new BusinessException(
                        ResultCode.SERVICE_UNAVAILABLE, "AI 服务繁忙，请稍后重试"));
                }
            } else {
                inFlight = existing;
            }
        }
        try {
            return inFlight.join();
        } catch (CompletionException ex) {
            throw unwrapCompletionException(ex);
        } finally {
            if (inFlight.isDone()) inFlightAskRequests.remove(cacheKey, inFlight);
        }
    }

    public List<AiSearchReference> searchNotes(String query, Long userId) {
        List<AiSearchReference> lexical = recallReferences(userId, query, AI_REFERENCE_LIMIT, demoAccessPolicy.isIsolatedWorkspace());
        List<AiSearchReference> vector = recallVectorReferences(userId, query, AI_REFERENCE_LIMIT);
        return mergeWithRrf(lexical, vector, AI_REFERENCE_LIMIT);
    }

    private void completeAiAnswerFuture(CompletableFuture<AiSearchAnswerResponse> future,
                                        AiSearchRequest request,
                                        Long userId,
                                        String cacheKey,
                                        boolean isolatedWorkspace) {
        if (future.isDone()) return;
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
        CompletableFuture<List<AiSearchReference>> vectorRecallFuture =
            (vectorSearchService == null || !vectorSearchService.isAvailable() || !StringUtils.hasText(request.getQuestion()))
                ? CompletableFuture.completedFuture(List.of())
                : safeSupplyAsync("vector recall", () -> recallVectorReferences(userId, request.getQuestion(), AI_REFERENCE_LIMIT), List.of());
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
            // 词法、向量、改写三路一起做 RRF。此前是先融合词法+向量、再把改写路拼在
            // 后面,而拼接在已有 5 条时直接返回,改写路的召回结果等于整段丢弃。
            references = directRecallFuture
                .thenCombine(vectorRecallFuture, RecallSet::new)
                .thenCombine(expandedRecallFuture, (recalls, expanded) -> fuseByRrf(
                    AI_REFERENCE_LIMIT, List.of(recalls.lexical(), recalls.vector(), expanded)))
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
            return recallReferencesFromDb(userId, keyword, limit);
        }
        return recallReferencesFromDb(userId, keyword, limit);
    }

    /**
     * FULLTEXT (ngram) recall first so each keyword no longer forces a full
     * content_plain scan; LIKE with an escaped keyword remains the fallback for
     * short keywords and environments without the FULLTEXT index.
     */
    private List<AiSearchReference> recallReferencesFromDb(Long userId, String keyword, int limit) {
        int cappedLimit = Math.min(limit, NoteKeywordSearcher.DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        List<com.natsu.lightbox.entity.NoteEntity> notes = null;
        if (keyword.trim().length() >= NoteKeywordSearcher.MIN_FULLTEXT_KEYWORD_LENGTH) {
            try {
                notes = noteMapper.searchByFulltext(userId, keyword, cappedLimit, 0);
            } catch (Exception ex) {
                log.warn("DB FULLTEXT AI recall failed, falling back to LIKE", ex);
            }
        }
        if (notes == null) {
            try {
                notes = noteMapper.searchByLike(userId, NoteKeywordSearcher.escapeLike(keyword), cappedLimit, 0);
            } catch (Exception ex) {
                log.warn("DB LIKE AI recall failed", ex);
                return List.of();
            }
        }
        return notes.stream()
            .map(note -> new AiSearchReference(note.getId(), note.getTitle(), TextUtils.summarize(note.getContentPlain(), 200)))
            .toList();
    }

    private List<AiSearchReference> recallVectorReferences(Long userId, String question, int limit) {
        if (vectorSearchService == null || !vectorSearchService.isAvailable() || !StringUtils.hasText(question)) {
            return List.of();
        }
        try {
            List<VectorSearchResult> results = vectorSearchService.search(userId, question, limit * 4, 0.35);
            Map<Long, AiSearchReference> unique = new LinkedHashMap<>();
            for (VectorSearchResult result : results) {
                var note = noteMapper.selectById(result.getNoteId());
                if (note == null || !userId.equals(note.getUserId()) || note.getDeletedAt() != null) continue;
                unique.putIfAbsent(result.getNoteId(), new AiSearchReference(result.getNoteId(),
                    note.getTitle(), TextUtils.summarize(result.getText(), 200)));
                if (unique.size() >= limit) break;
            }
            return new ArrayList<>(unique.values());
        } catch (Exception ex) {
            log.warn("Vector recall failed, bypassing", ex);
            return List.of();
        }
    }

    /**
     * 倒数排序融合:每一路按名次贡献 1 / (k + rank + 1)(rank 从 0 起,与 RRF 原始
     * 定义一致),因此在多路都靠前的文档会排到只在单路靠前的文档之前。传入一路时
     * 结果等价于该路原序,调用方不必再为"某一路返回空"单独分支。
     */
    private List<AiSearchReference> fuseByRrf(int limit, List<List<AiSearchReference>> rankedLists) {
        final int k = 60;
        Map<Long, Double> rrfScores = new LinkedHashMap<>();
        Map<Long, AiSearchReference> refMap = new LinkedHashMap<>();

        for (List<AiSearchReference> ranked : rankedLists) {
            if (ranked == null) {
                continue;
            }
            Set<Long> seen = new java.util.HashSet<>();
            for (int rank = 0; rank < ranked.size(); rank++) {
                AiSearchReference ref = ranked.get(rank);
                if (!seen.add(ref.noteId())) continue;
                rrfScores.merge(ref.noteId(), 1.0 / (k + rank + 1), Double::sum);
                refMap.putIfAbsent(ref.noteId(), ref);
            }
        }

        List<Map.Entry<Long, Double>> sorted = new ArrayList<>(rrfScores.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));

        List<AiSearchReference> fused = new ArrayList<>();
        for (Map.Entry<Long, Double> entry : sorted) {
            if (fused.size() >= limit) {
                break;
            }
            fused.add(refMap.get(entry.getKey()));
        }
        return fused;
    }

    private List<AiSearchReference> mergeWithRrf(List<AiSearchReference> lexicalReferences,
                                                 List<AiSearchReference> vectorReferences,
                                                 int limit) {
        return fuseByRrf(limit, List.of(
            lexicalReferences == null ? List.<AiSearchReference>of() : lexicalReferences,
            vectorReferences == null ? List.<AiSearchReference>of() : vectorReferences));
    }

    /** 一次问答已经拿到的两路核心召回,用于与改写路一起做三路融合。 */
    private record RecallSet(List<AiSearchReference> lexical, List<AiSearchReference> vector) {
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
        String version = aiSearchCacheService.getSearchCacheVersion(userId);
        String questionHash = DigestUtils.md5DigestAsHex(normalizedQuestion.getBytes(StandardCharsets.UTF_8));
        return AI_ASK_CACHE_KEY_PREFIX + userId + ":" + version + ":" + questionHash;
    }
}
