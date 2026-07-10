package com.natsu.lightbox.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class SemanticCacheService {

    private static final String CACHE_KEY_PREFIX = "lightbox:semantic-cache:";
    private static final int MAX_CACHED_ITEMS = 50;
    private static final Duration CACHE_TTL = Duration.ofHours(24);
    private static final double SIMILARITY_THRESHOLD = 0.95;

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public SemanticCacheService(AiClient aiClient,
                                AiProperties aiProperties,
                                StringRedisTemplate redisTemplate,
                                ObjectMapper objectMapper) {
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public AiSearchAnswerResponse get(Long userId, String question) {
        if (!aiProperties.isEnabled() || !StringUtils.hasText(question)) {
            return null;
        }
        try {
            float[] questionEmbedding = aiClient.embed(question);
            if (questionEmbedding.length == 0) {
                return null;
            }
            String cacheKey = buildCacheKey(userId);
            Map<Object, Object> entries = redisTemplate.opsForHash().entries(cacheKey);
            if (entries.isEmpty()) {
                return null;
            }

            CacheEntry best = null;
            double bestScore = 0;
            for (Object value : entries.values()) {
                CacheEntry entry = objectMapper.readValue(
                        (String) value, CacheEntry.class);
                double score = cosineSimilarity(questionEmbedding, entry.getEmbedding());
                if (score > bestScore) {
                    bestScore = score;
                    best = entry;
                }
            }

            if (best != null && bestScore >= SIMILARITY_THRESHOLD) {
                log.info("Semantic cache hit, userId={}, similarity={}",
                        userId, String.format(Locale.ROOT, "%.4f", bestScore));
                redisTemplate.expire(cacheKey, CACHE_TTL);
                return best.getAnswer();
            }
        } catch (Exception ex) {
            log.warn("Semantic cache lookup failed, userId={}", userId, ex);
        }
        return null;
    }

    public void put(Long userId, String question, AiSearchAnswerResponse answer) {
        if (!aiProperties.isEnabled() || !StringUtils.hasText(question) || answer == null) {
            return;
        }
        try {
            float[] questionEmbedding = aiClient.embed(question);
            if (questionEmbedding.length == 0) {
                return;
            }

            String cacheKey = buildCacheKey(userId);
            String entryId = DigestUtils.md5DigestAsHex(question.getBytes(StandardCharsets.UTF_8));

            CacheEntry entry = new CacheEntry();
            entry.setQuestion(question);
            entry.setEmbedding(questionEmbedding);
            entry.setAnswer(answer);

            redisTemplate.opsForHash().put(cacheKey, entryId,
                    objectMapper.writeValueAsString(entry));

            Long size = redisTemplate.opsForHash().size(cacheKey);
            if (size != null && size > MAX_CACHED_ITEMS) {
                List<Object> allKeys = new ArrayList<>(
                        redisTemplate.opsForHash().keys(cacheKey));
                int toRemove = (int) (size - MAX_CACHED_ITEMS);
                if (toRemove > 0 && toRemove < allKeys.size()) {
                    for (int i = 0; i < toRemove && i < allKeys.size(); i++) {
                        redisTemplate.opsForHash().delete(cacheKey, allKeys.get(i));
                    }
                }
            }

            redisTemplate.expire(cacheKey, CACHE_TTL);
            log.debug("Stored semantic cache entry, userId={}, cachedKey={}", userId, entryId);
        } catch (Exception ex) {
            log.warn("Semantic cache store failed, userId={}", userId, ex);
        }
    }

    public void evict(Long userId) {
        if (userId == null) {
            return;
        }
        try {
            redisTemplate.delete(buildCacheKey(userId));
        } catch (Exception ex) {
            log.warn("Semantic cache eviction failed, userId={}", userId, ex);
        }
    }

    static double cosineSimilarity(float[] a, float[] b) {
        if (a.length != b.length || a.length == 0) {
            return 0;
        }
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        if (denom == 0) {
            return 0;
        }
        return dot / denom;
    }

    private String buildCacheKey(Long userId) {
        return CACHE_KEY_PREFIX + userId;
    }

    @Data
    static class CacheEntry {
        private String question;
        private float[] embedding;
        private AiSearchAnswerResponse answer;
    }
}
