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
            if (summary != null && !summary.isBlank()) {
                int updated = noteMapper.update(null, new UpdateWrapper<NoteEntity>()
                    .eq("id", noteEntity.getId())
                    .eq("user_id", noteEntity.getUserId())
                    .eq("title", title)
                    .eq("content_plain", content)
                    .isNull("deleted_at")
                    .set("summary", summary));
                if (updated > 0) {
                    log.info("Generated summary for noteId={}", noteEntity.getId());
                } else {
                    log.debug("Skipped stale summary for noteId={}", noteEntity.getId());
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to generate summary for noteId={}", noteEntity.getId(), ex);
        }
    }

    private boolean isAiEnabled() {
        if (aiConfigService != null) {
            return aiConfigService.isAiEnabled();
        }
        return aiProperties.isEnabled();
    }
}
