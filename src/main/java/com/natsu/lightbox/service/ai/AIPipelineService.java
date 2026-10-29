package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
public class AIPipelineService {

    private static final char FINGERPRINT_SEPARATOR = '\u0001';

    private final AiTagService aiTagService;
    private final AiSummaryService aiSummaryService;
    private final AiKeywordService aiKeywordService;
    private final VectorSearchService vectorSearchService;
    private final AiPipelineTaskRunner taskRunner;
    private final Executor aiTaskExecutor;

    public AIPipelineService(AiTagService aiTagService,
                             AiSummaryService aiSummaryService,
                             AiKeywordService aiKeywordService,
                             AiPipelineTaskRunner taskRunner,
                             @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this(aiTagService, aiSummaryService, aiKeywordService, null, taskRunner, aiTaskExecutor);
    }

    @Autowired
    public AIPipelineService(AiTagService aiTagService,
                             AiSummaryService aiSummaryService,
                             AiKeywordService aiKeywordService,
                             @Autowired(required = false) VectorSearchService vectorSearchService,
                             AiPipelineTaskRunner taskRunner,
                             @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this.aiTagService = aiTagService;
        this.aiSummaryService = aiSummaryService;
        this.aiKeywordService = aiKeywordService;
        this.vectorSearchService = vectorSearchService;
        this.taskRunner = taskRunner;
        this.aiTaskExecutor = aiTaskExecutor;
    }

    /** Legacy in-memory entry point; production mutations enqueue a durable AI_PIPELINE task. */
    @Deprecated
    public void afterNoteSaved(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null) {
            return;
        }
        String fingerprint = fingerprint(noteEntity);
        Long noteId = noteEntity.getId();
        Long userId = noteEntity.getUserId();

        aiTaskExecutor.execute(() ->
            taskRunner.run("tag", noteId, userId, fingerprint, () -> aiTagService.sendRecommendationTask(noteEntity)));
        aiTaskExecutor.execute(() ->
            taskRunner.run("summary", noteId, userId, fingerprint, () -> aiSummaryService.generateSummary(noteEntity)));
        aiTaskExecutor.execute(() ->
            taskRunner.run("keyword", noteId, userId, fingerprint, () -> aiKeywordService.extractKeywords(noteEntity)));
        if (vectorSearchService != null && vectorSearchService.isAvailable()) {
            aiTaskExecutor.execute(() ->
                taskRunner.run("vector-index", noteId, userId, fingerprint, () ->
                    vectorSearchService.indexNote(userId, noteId, noteEntity.getTitle(), noteEntity.getContentPlain())));
        }
    }

    public void processNoteSync(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null) {
            return;
        }
        String fingerprint = fingerprint(noteEntity);
        Long noteId = noteEntity.getId();
        Long userId = noteEntity.getUserId();

        taskRunner.runPersistent("tag", noteId, userId, fingerprint, () -> aiTagService.sendRecommendationTask(noteEntity));
        taskRunner.runPersistent("summary", noteId, userId, fingerprint, () -> aiSummaryService.generateSummary(noteEntity));
        taskRunner.runPersistent("keyword", noteId, userId, fingerprint, () -> aiKeywordService.extractKeywords(noteEntity));
        if (vectorSearchService != null && vectorSearchService.isAvailable()) {
            taskRunner.runPersistent("vector-index", noteId, userId, fingerprint, () ->
                vectorSearchService.indexNote(userId, noteId, noteEntity.getTitle(), noteEntity.getContentPlain()));
        }
    }

    public String fingerprint(NoteEntity noteEntity) {
        String raw = (noteEntity.getTitle() == null ? "" : noteEntity.getTitle())
            + FINGERPRINT_SEPARATOR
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
            return Integer.toHexString(raw.hashCode());
        }
    }
}
