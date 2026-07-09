package com.natsu.lightbox.service;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.search.NoteChunkDocument;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.stereotype.Service;

/**
 * Generates embeddings for note chunks and stores them in Elasticsearch
 * for dense (semantic) retrieval.
 */
@Slf4j
@Service
public class EmbeddingService {

    private final ElasticsearchOperations elasticsearchOperations;
    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final MarkdownChunkingService chunkingService;
    private final Executor aiTaskExecutor;

    public EmbeddingService(ElasticsearchOperations elasticsearchOperations,
                            AiClient aiClient,
                            AiProperties aiProperties,
                            MarkdownChunkingService chunkingService,
                            @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.chunkingService = chunkingService;
        this.aiTaskExecutor = aiTaskExecutor;
    }

    /**
     * Generate embeddings for all chunks of a note and store them in ES.
     */
    public void embedAndStore(NoteEntity noteEntity) {
        if (noteEntity == null || !aiProperties.isEnabled()) {
            return;
        }
        try {
            List<MarkdownChunkingService.Chunk> chunks = chunkingService.chunk(
                noteEntity.getTitle(), noteEntity.getContentPlain());
            if (chunks.isEmpty()) {
                return;
            }

            // Delete existing chunks for this note
            deleteChunks(noteEntity.getId(), noteEntity.getUserId());

            List<NoteChunkDocument> documents = new ArrayList<>();
            for (MarkdownChunkingService.Chunk chunk : chunks) {
                float[] embedding = aiClient.embed(chunk.text());
                if (embedding.length == 0) {
                    continue;
                }
                documents.add(NoteChunkDocument.builder()
                    .id(buildChunkId(noteEntity.getId(), noteEntity.getUserId(), chunk.index()))
                    .noteId(noteEntity.getId())
                    .userId(noteEntity.getUserId())
                    .chunkIndex(chunk.index())
                    .chunkText(chunk.text())
                    .embedding(embedding)
                    .build());
            }

            if (!documents.isEmpty()) {
                elasticsearchOperations.save(documents);
                log.info("Stored {} embeddings for noteId={}", documents.size(), noteEntity.getId());
            }
        } catch (Exception ex) {
            log.warn("Failed to embed noteId={}", noteEntity.getId(), ex);
        }
    }

    /**
     * Schedule async embedding after note save.
     */
    public void embedAndStoreAsync(NoteEntity noteEntity) {
        if (noteEntity == null || !aiProperties.isEnabled()) {
            return;
        }
        aiTaskExecutor.execute(() -> embedAndStore(noteEntity));
    }

    /**
     * Delete all chunk documents for a note.
     */
    public void deleteChunks(Long noteId, Long userId) {
        try {
            // Search for matching chunks first, then delete by ID
            org.springframework.data.elasticsearch.client.elc.NativeQuery deleteQuery =
                new org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder()
                    .withQuery(q -> q.bool(b -> b
                        .must(m -> m.term(t -> t.field("noteId").value(noteId)))
                        .must(m -> m.term(t -> t.field("userId").value(userId)))))
                    .build();
            var indexCoordinates = elasticsearchOperations.getIndexCoordinatesFor(NoteChunkDocument.class);
            var hits = elasticsearchOperations.search(deleteQuery, NoteChunkDocument.class, indexCoordinates);
            for (var hit : hits) {
                elasticsearchOperations.delete(hit.getId(), indexCoordinates);
            }
        } catch (Exception ex) {
            log.warn("Failed to delete chunks for noteId={}", noteId, ex);
        }
    }

    public static String buildChunkId(Long noteId, Long userId, int chunkIndex) {
        return userId + "_" + noteId + "_" + chunkIndex;
    }

    private static String buildChunkIdPrefix(Long noteId, Long userId) {
        return userId + "_" + noteId + "_";
    }

    /**
     * Embed a query text and return the vector.
     */
    public float[] embedQuery(String query) {
        if (!aiProperties.isEnabled()) {
            return new float[0];
        }
        try {
            return aiClient.embed(query);
        } catch (Exception ex) {
            log.warn("Failed to embed query", ex);
            return new float[0];
        }
    }
}
