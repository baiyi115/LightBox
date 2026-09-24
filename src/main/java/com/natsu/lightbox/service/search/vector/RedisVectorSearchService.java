package com.natsu.lightbox.service.search.vector;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class RedisVectorSearchService implements VectorSearchService {

    private static final String CHUNK_KEY_PREFIX = "lightbox:vec:chunk:";
    private static final String NOTE_CHUNKS_KEY_PREFIX = "lightbox:vec:note_chunks:";
    private static final String USER_NOTES_KEY_PREFIX = "lightbox:vec:user_notes:";

    private final StringRedisTemplate redisTemplate;
    private final EmbeddingClient embeddingClient;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;
    private final TextChunker textChunker = new TextChunker(300, 40);

    public RedisVectorSearchService(StringRedisTemplate redisTemplate,
                                    EmbeddingClient embeddingClient,
                                    AiProperties aiProperties,
                                    ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.embeddingClient = embeddingClient;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean isAvailable() {
        // Delegate the switch entirely to the embedding client, which resolves
        // it from the effective config (admin row wins, properties fall back).
        // Checking AiProperties here as well made an environment variable
        // silently disable indexing even when the UI had it enabled — and the
        // indexer no-ops, so the pipeline still reported success.
        return embeddingClient.isAvailable();
    }

    @Override
    public void indexNote(Long userId, Long noteId, String title, String contentPlain) {
        if (userId == null || noteId == null || !isAvailable()) {
            return;
        }

        try {
            // Delete previous chunks for this note first
            deleteNote(userId, noteId);

            if (!StringUtils.hasText(contentPlain) && !StringUtils.hasText(title)) {
                return;
            }

            String fullText = StringUtils.hasText(title) ? (title + "\n\n" + (contentPlain != null ? contentPlain : "")) : contentPlain;
            List<TextChunker.Chunk> chunks = textChunker.split(fullText);
            if (chunks.isEmpty()) {
                return;
            }

            List<String> chunkTexts = chunks.stream().map(TextChunker.Chunk::text).toList();
            List<List<Float>> vectors = embeddingClient.embedBatch(chunkTexts);
            if (vectors.isEmpty() || vectors.size() != chunks.size()) {
                log.warn("Vector embeddings returned empty or mismatched for noteId={}", noteId);
                return;
            }

            String noteChunksKey = NOTE_CHUNKS_KEY_PREFIX + userId + ":" + noteId;
            Set<String> chunkKeys = new HashSet<>();

            for (int i = 0; i < chunks.size(); i++) {
                TextChunker.Chunk chunk = chunks.get(i);
                List<Float> vector = vectors.get(i);
                String chunkKey = CHUNK_KEY_PREFIX + userId + ":" + noteId + ":" + chunk.index();

                Map<String, String> hash = new HashMap<>();
                hash.put("userId", String.valueOf(userId));
                hash.put("noteId", String.valueOf(noteId));
                hash.put("chunkIndex", String.valueOf(chunk.index()));
                hash.put("title", title != null ? title : "");
                hash.put("text", chunk.text());
                hash.put("vector", objectMapper.writeValueAsString(vector));

                redisTemplate.opsForHash().putAll(chunkKey, hash);
                chunkKeys.add(chunkKey);
            }

            if (!chunkKeys.isEmpty()) {
                redisTemplate.opsForSet().add(noteChunksKey, chunkKeys.toArray(new String[0]));
                redisTemplate.opsForSet().add(USER_NOTES_KEY_PREFIX + userId, String.valueOf(noteId));
            }
            log.debug("Successfully indexed noteId={} with {} vector chunks", noteId, chunks.size());
        } catch (Exception ex) {
            log.warn("Failed to index note vectors for noteId={}: {}", noteId, ex.getMessage());
        }
    }

    @Override
    public void deleteNote(Long userId, Long noteId) {
        if (userId == null || noteId == null) {
            return;
        }
        try {
            String noteChunksKey = NOTE_CHUNKS_KEY_PREFIX + userId + ":" + noteId;
            Set<String> chunkKeys = redisTemplate.opsForSet().members(noteChunksKey);
            if (chunkKeys != null && !chunkKeys.isEmpty()) {
                redisTemplate.delete(chunkKeys);
            }
            redisTemplate.delete(noteChunksKey);
            redisTemplate.opsForSet().remove(USER_NOTES_KEY_PREFIX + userId, String.valueOf(noteId));
        } catch (Exception ex) {
            log.warn("Failed to delete vector chunks for noteId={}: {}", noteId, ex.getMessage());
        }
    }

    @Override
    public List<VectorSearchResult> search(Long userId, String query, int limit, double minScore) {
        if (userId == null || !StringUtils.hasText(query) || !isAvailable()) {
            return List.of();
        }

        try {
            List<Float> queryVector = embeddingClient.embed(query);
            if (queryVector.isEmpty()) {
                return List.of();
            }

            Set<String> noteIds = redisTemplate.opsForSet().members(USER_NOTES_KEY_PREFIX + userId);
            if (noteIds == null || noteIds.isEmpty()) {
                return List.of();
            }

            List<VectorSearchResult> results = new ArrayList<>();
            for (String noteIdStr : noteIds) {
                String noteChunksKey = NOTE_CHUNKS_KEY_PREFIX + userId + ":" + noteIdStr;
                Set<String> chunkKeys = redisTemplate.opsForSet().members(noteChunksKey);
                if (chunkKeys == null || chunkKeys.isEmpty()) {
                    continue;
                }

                for (String chunkKey : chunkKeys) {
                    Map<Object, Object> entries = redisTemplate.opsForHash().entries(chunkKey);
                    if (entries.isEmpty() || !entries.containsKey("vector")) {
                        continue;
                    }

                    String vectorJson = (String) entries.get("vector");
                    List<Float> chunkVector = objectMapper.readValue(vectorJson, new TypeReference<List<Float>>() {});
                    double similarity = VectorMath.cosineSimilarity(queryVector, chunkVector);

                    if (similarity >= minScore) {
                        Long noteId = Long.parseLong((String) entries.get("noteId"));
                        Integer chunkIndex = Integer.parseInt((String) entries.get("chunkIndex"));
                        String title = (String) entries.get("title");
                        String text = (String) entries.get("text");

                        results.add(VectorSearchResult.builder()
                            .noteId(noteId)
                            .chunkIndex(chunkIndex)
                            .title(title)
                            .text(text)
                            .score(similarity)
                            .build());
                    }
                }
            }

            results.sort((a, b) -> Double.compare(b.getScore(), a.getScore()));
            return results.stream().limit(limit).toList();
        } catch (Exception ex) {
            log.warn("Vector similarity search failed for query='{}': {}", query, ex.getMessage());
            return List.of();
        }
    }
}
