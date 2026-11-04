package com.natsu.lightbox.service.ai;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.async.TaskSkippedException;
import java.time.LocalDateTime;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AiSummaryService {

    private final AiClient aiClient;
    private final AiRateLimiter aiRateLimiter;
    private final NoteMapper noteMapper;

    /** The stored summary was generated from exactly this title and text. */
    public static boolean isCurrent(NoteEntity note) {
        return note.getSummary() != null && Objects.equals(note.getSummaryFingerprint(), ContentFingerprint.of(note));
    }

    /**
     * One model call, then a conditional write: the summary lands only if the
     * note still has the text it was generated from. Failures propagate so the
     * outbox retries them; a lost race is a skip.
     */
    public void generateSummary(NoteEntity note) {
        String title = Objects.toString(note.getTitle(), "");
        String content = Objects.toString(note.getContentPlain(), "");
        aiRateLimiter.acquireForTask();
        String summary;
        try {
            summary = aiClient.summarize(title, content);
        } catch (Exception ex) {
            throw new IllegalStateException("AI summary generation failed", ex);
        }
        if (summary == null || summary.isBlank()) {
            throw new IllegalStateException("AI returned an empty summary");
        }
        int updated = noteMapper.update(
                null,
                new UpdateWrapper<NoteEntity>()
                        .eq("id", note.getId())
                        .eq("user_id", note.getUserId())
                        .eq("title", title)
                        .eq("content_plain", content)
                        .isNull("deleted_at")
                        .set("summary", summary)
                        .set("summary_fingerprint", ContentFingerprint.of(title, content))
                        .set("summary_generated_at", LocalDateTime.now()));
        if (updated == 0) {
            throw new TaskSkippedException("Summary source changed during generation");
        }
        log.info("Generated summary for noteId={}", note.getId());
    }
}
