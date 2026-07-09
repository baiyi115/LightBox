package com.natsu.lightbox.service;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Generates AI-powered summaries for notes and persists them.
 */
@Slf4j
@Service
public class AiSummaryService {

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final NoteMapper noteMapper;

    public AiSummaryService(AiClient aiClient,
                            AiProperties aiProperties,
                            NoteMapper noteMapper) {
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.noteMapper = noteMapper;
    }

    public void generateSummary(NoteEntity noteEntity) {
        if (noteEntity == null || !aiProperties.isEnabled()) {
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
                noteEntity.setSummary(summary);
                noteMapper.updateById(noteEntity);
                log.info("Generated summary for noteId={}", noteEntity.getId());
            }
        } catch (Exception ex) {
            log.warn("Failed to generate summary for noteId={}", noteEntity.getId(), ex);
        }
    }
}
