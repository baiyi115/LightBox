package com.natsu.lightbox.service;

import com.natsu.lightbox.entity.NoteEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Orchestrates parallel AI tasks after note creation/update:
 * 1. Embedding generation  -> ES dense_vector
 * 2. Tag recommendation    -> AiTagService
 * 3. Auto summary          -> AiClient.summarize()
 * 4. Keyword extraction    -> AiClient.extractKeywords()
 *
 * <p>Each task runs through {@link AiPipelineTaskRunner}, which adds idempotency
 * (keyed on note content fingerprint), retry with exponential backoff, a
 * dead-letter queue for exhausted tasks, and token-bucket AI rate limiting.
 */
@Slf4j
@Service
public class AIPipelineService {

    private final EmbeddingService embeddingService;
    private final AiTagService aiTagService;
    private final AiSummaryService aiSummaryService;
    private final AiKeywordService aiKeywordService;
    private final AiPipelineTaskRunner taskRunner;
    private final Executor aiTaskExecutor;

    public AIPipelineService(EmbeddingService embeddingService,
                             AiTagService aiTagService,
                             AiSummaryService aiSummaryService,
                             AiKeywordService aiKeywordService,
                             AiPipelineTaskRunner taskRunner,
                             @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this.embeddingService = embeddingService;
        this.aiTagService = aiTagService;
        this.aiSummaryService = aiSummaryService;
        this.aiKeywordService = aiKeywordService;
        this.taskRunner = taskRunner;
        this.aiTaskExecutor = aiTaskExecutor;
    }

    /**
     * Trigger all 4 AI pipeline tasks in parallel after note save. A content
     * fingerprint (noteId + version) makes each task idempotent, so retries or
     * duplicate save events do not re-run work for an unchanged note version.
     */
    public void afterNoteSaved(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null) {
            return;
        }
        String fingerprint = fingerprint(noteEntity);
        Long noteId = noteEntity.getId();

        aiTaskExecutor.execute(() ->
            taskRunner.run("embedding", noteId, fingerprint, () -> embeddingService.embedAndStore(noteEntity)));
        aiTaskExecutor.execute(() ->
            taskRunner.run("tag", noteId, fingerprint, () -> aiTagService.sendRecommendationTask(noteEntity)));
        aiTaskExecutor.execute(() ->
            taskRunner.run("summary", noteId, fingerprint, () -> aiSummaryService.generateSummary(noteEntity)));
        aiTaskExecutor.execute(() ->
            taskRunner.run("keyword", noteId, fingerprint, () -> aiKeywordService.extractKeywords(noteEntity)));
    }

    /**
     * Build a stable fingerprint of the note version so idempotency keys change
     * only when the meaningful content changes.
     */
    private String fingerprint(NoteEntity noteEntity) {
        String raw = (noteEntity.getTitle() == null ? "" : noteEntity.getTitle())
            + ''
            + (noteEntity.getContentPlain() == null ? "" : noteEntity.getContentPlain());
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            // SHA-256 is always available; fall back to a length-based token if not.
            return Integer.toHexString(raw.hashCode());
        }
    }
}
