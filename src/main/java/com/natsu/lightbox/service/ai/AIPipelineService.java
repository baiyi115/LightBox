package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.entity.NoteEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Service
public class AIPipelineService {

    private static final char FINGERPRINT_SEPARATOR = '\u0001';

    private final AiTagService aiTagService;
    private final AiSummaryService aiSummaryService;
    private final AiKeywordService aiKeywordService;
    private final AiPipelineTaskRunner taskRunner;
    private final Executor aiTaskExecutor;

    public AIPipelineService(AiTagService aiTagService,
                             AiSummaryService aiSummaryService,
                             AiKeywordService aiKeywordService,
                             AiPipelineTaskRunner taskRunner,
                             @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this.aiTagService = aiTagService;
        this.aiSummaryService = aiSummaryService;
        this.aiKeywordService = aiKeywordService;
        this.taskRunner = taskRunner;
        this.aiTaskExecutor = aiTaskExecutor;
    }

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
    }

    public void processNoteSync(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null) {
            return;
        }
        String fingerprint = fingerprint(noteEntity);
        Long noteId = noteEntity.getId();
        Long userId = noteEntity.getUserId();

        taskRunner.run("tag", noteId, userId, fingerprint, () -> aiTagService.sendRecommendationTask(noteEntity));
        taskRunner.run("summary", noteId, userId, fingerprint, () -> aiSummaryService.generateSummary(noteEntity));
        taskRunner.run("keyword", noteId, userId, fingerprint, () -> aiKeywordService.extractKeywords(noteEntity));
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
