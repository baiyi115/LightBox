package com.natsu.lightbox.service;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.mq.AiTagMessage;
import com.natsu.lightbox.service.ai.mq.AiTagMessageProducer;
import java.util.List;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AiTagService {

    private final AiTagMessageProducer producer;
    private final AiClient aiClient;
    private final TagService tagService;
    private final Executor aiTaskExecutor;
    private final AiProperties aiProperties;

    public AiTagService(ObjectProvider<AiTagMessageProducer> producerProvider,
                        AiClient aiClient,
                        TagService tagService,
                        @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                        AiProperties aiProperties) {
        this.producer = producerProvider.getIfAvailable();
        this.aiClient = aiClient;
        this.tagService = tagService;
        this.aiTaskExecutor = aiTaskExecutor;
        this.aiProperties = aiProperties;
    }

    public void sendRecommendationTask(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null || noteEntity.getUserId() == null) {
            return;
        }
        if (!aiProperties.isAutoApplyTagsEnabled()) {
            log.info("AI auto tag is disabled, skip noteId={}", noteEntity.getId());
            return;
        }
        if (producer != null) {
            AiTagMessage message = new AiTagMessage();
            message.setNoteId(noteEntity.getId());
            message.setUserId(noteEntity.getUserId());
            message.setTitle(noteEntity.getTitle());
            message.setContentPlain(noteEntity.getContentPlain());
            producer.sendQuietly(message);
            return;
        }
        if (!aiProperties.isEnabled()) {
            log.info("AI tag is disabled, skip noteId={}", noteEntity.getId());
            return;
        }
        aiTaskExecutor.execute(() -> applyRecommendedTags(noteEntity));
    }

    private void applyRecommendedTags(NoteEntity noteEntity) {
        try {
            List<String> tags = aiClient.recommendTags(noteEntity.getTitle(), noteEntity.getContentPlain());
            if (tags.isEmpty()) {
                log.info("AI returned empty tags for noteId={}", noteEntity.getId());
                return;
            }
            tagService.applyRecommendedTags(noteEntity.getId(), noteEntity.getUserId(), tags);
        } catch (Exception ex) {
            log.warn("Failed to generate AI tags for noteId={}", noteEntity.getId(), ex);
        }
    }
}

