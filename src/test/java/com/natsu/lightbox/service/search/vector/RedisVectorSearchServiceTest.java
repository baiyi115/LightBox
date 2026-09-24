package com.natsu.lightbox.service.search.vector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

class RedisVectorSearchServiceTest {

    private StringRedisTemplate redisTemplate;
    private EmbeddingClient embeddingClient;
    private AiProperties aiProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private RedisVectorSearchService vectorSearchService;
    private HashOperations<String, Object, Object> hashOps;
    private SetOperations<String, String> setOps;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        embeddingClient = mock(EmbeddingClient.class);
        hashOps = mock(HashOperations.class);
        setOps = mock(SetOperations.class);

        when(redisTemplate.opsForHash()).thenReturn(hashOps);
        when(redisTemplate.opsForSet()).thenReturn(setOps);

        aiProperties = new AiProperties();
        aiProperties.setVectorSearchEnabled(true);

        vectorSearchService = new RedisVectorSearchService(
            redisTemplate, embeddingClient, aiProperties, objectMapper);
    }

    @Test
    void isAvailableShouldDelegateToTheEmbeddingClient() {
        when(embeddingClient.isAvailable()).thenReturn(true);
        assertThat(vectorSearchService.isAvailable()).isTrue();

        when(embeddingClient.isAvailable()).thenReturn(false);
        assertThat(vectorSearchService.isAvailable()).isFalse();

        // The switch belongs to the embedding client's effective config (admin
        // row first, properties as fallback). Reading AiProperties here as well
        // let a stale env var disable indexing while the UI showed it enabled —
        // and the indexer no-ops, so the pipeline still reported success.
        aiProperties.setVectorSearchEnabled(false);
        when(embeddingClient.isAvailable()).thenReturn(true);
        assertThat(vectorSearchService.isAvailable()).isTrue();
    }

    @Test
    void indexNoteShouldChunkAndStoreInRedis() {
        when(embeddingClient.isAvailable()).thenReturn(true);
        when(embeddingClient.embedBatch(anyList())).thenReturn(List.of(
            List.of(0.1f, 0.2f, 0.3f)
        ));

        vectorSearchService.indexNote(1L, 100L, "Note Title", "Note content for testing semantic indexing.");

        verify(hashOps).putAll(eq("lightbox:vec:chunk:1:100:0"), any(Map.class));
        verify(setOps).add(eq("lightbox:vec:user_notes:1"), eq("100"));
    }

    @Test
    void searchShouldCalculateCosineSimilarityAndRank() throws Exception {
        when(embeddingClient.isAvailable()).thenReturn(true);
        when(embeddingClient.embed("distributed cache")).thenReturn(List.of(1.0f, 0.0f));

        when(setOps.members("lightbox:vec:user_notes:1")).thenReturn(Set.of("100", "200"));
        when(setOps.members("lightbox:vec:note_chunks:1:100")).thenReturn(Set.of("lightbox:vec:chunk:1:100:0"));
        when(setOps.members("lightbox:vec:note_chunks:1:200")).thenReturn(Set.of("lightbox:vec:chunk:1:200:0"));

        Map<Object, Object> hash100 = Map.of(
            "userId", "1",
            "noteId", "100",
            "chunkIndex", "0",
            "title", "Redis Architecture",
            "text", "Deep dive into Redis cache memory policy and cluster.",
            "vector", objectMapper.writeValueAsString(List.of(0.9f, 0.1f))
        );

        Map<Object, Object> hash200 = Map.of(
            "userId", "1",
            "noteId", "200",
            "chunkIndex", "0",
            "title", "Cooking Recipes",
            "text", "Delicious pasta with tomato sauce.",
            "vector", objectMapper.writeValueAsString(List.of(0.0f, 1.0f))
        );

        when(hashOps.entries("lightbox:vec:chunk:1:100:0")).thenReturn(hash100);
        when(hashOps.entries("lightbox:vec:chunk:1:200:0")).thenReturn(hash200);

        List<VectorSearchResult> results = vectorSearchService.search(1L, "distributed cache", 5, 0.5);

        assertThat(results).hasSize(1);
        assertThat(results.get(0).getNoteId()).isEqualTo(100L);
        assertThat(results.get(0).getTitle()).isEqualTo("Redis Architecture");
        assertThat(results.get(0).getScore()).isGreaterThan(0.8);
    }
}
