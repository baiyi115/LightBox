package com.natsu.lightbox.service.ai;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AiSummaryService {

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final AiConfigService aiConfigService;
    private final NoteMapper noteMapper;

    public AiSummaryService(AiClient aiClient,
                            AiProperties aiProperties,
                            NoteMapper noteMapper) {
        this(aiClient, aiProperties, null, noteMapper);
    }

    @Autowired
    public AiSummaryService(AiClient aiClient,
                            AiProperties aiProperties,
                            AiConfigService aiConfigService,
                            NoteMapper noteMapper) {
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.aiConfigService = aiConfigService;
        this.noteMapper = noteMapper;
    }

    public void generateSummary(NoteEntity noteEntity) {
        if (noteEntity == null || !isAiEnabled()) {
            return;
        }
        try {
            String title = noteEntity.getTitle() != null ? noteEntity.getTitle() : "";
            String content = noteEntity.getContentPlain() != null ? noteEntity.getContentPlain() : "";
            if (title.isBlank() && content.isBlank()) {
                return;
            }
            String summary = aiClient.summarize(title, content);
            if (summary == null || summary.isBlank()) throw new IllegalStateException("AI returned an empty summary");
            if (!summary.isBlank()) {
                int updated = noteMapper.update(null, new UpdateWrapper<NoteEntity>()
                    .eq("id", noteEntity.getId())
                    .eq("user_id", noteEntity.getUserId())
                    .eq("title", title)
                    .eq("content_plain", content)
                    .isNull("deleted_at")
                    .set("summary", summary)
                    .set("summary_fingerprint", contentFingerprint(title, content))
                    .set("summary_generated_at", java.time.LocalDateTime.now()));
                if (updated > 0) {
                    log.info("Generated summary for noteId={}", noteEntity.getId());
                } else {
                    throw new com.natsu.lightbox.service.async.TaskSkippedException("Summary source changed during generation");
                }
            }
        } catch (com.natsu.lightbox.service.async.TaskSkippedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("AI summary generation failed", ex);
        }
    }

    public static String contentFingerprint(String title, String content) {
        return org.springframework.util.DigestUtils.md5DigestAsHex((java.util.Objects.toString(title, "")
            + "\0" + java.util.Objects.toString(content, "")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private boolean isAiEnabled() {
        if (aiConfigService != null) {
            return aiConfigService.isAiEnabled();
        }
        return aiProperties.isEnabled();
    }
}
