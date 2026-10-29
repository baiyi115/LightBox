package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.TagService;
import java.util.List;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class AiTagService {

    private final AiClient aiClient;
    private final TagService tagService;
    private final Executor aiTaskExecutor;
    private final AiProperties aiProperties;
    private final AiConfigService aiConfigService;

    public AiTagService(AiClient aiClient,
                        TagService tagService,
                        @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                        AiProperties aiProperties) {
        this(aiClient, tagService, aiTaskExecutor, aiProperties, null);
    }

    @Autowired
    public AiTagService(AiClient aiClient,
                        TagService tagService,
                        @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                        AiProperties aiProperties,
                        AiConfigService aiConfigService) {
        this.aiClient = aiClient;
        this.tagService = tagService;
        this.aiTaskExecutor = aiTaskExecutor;
        this.aiConfigService = aiConfigService;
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
        if (!isAiEnabled()) {
            log.info("AI tag is disabled, skip noteId={}", noteEntity.getId());
            return;
        }
        applyRecommendedTags(noteEntity);
    }

    private void applyRecommendedTags(NoteEntity noteEntity) {
        try {
            List<String> tags = aiClient.recommendTags(noteEntity.getTitle(), noteEntity.getContentPlain());
            if (tags.isEmpty()) {
                log.info("AI returned empty tags for noteId={}", noteEntity.getId());
                return;
            }
            tagService.applyRecommendedTagsForVersion(noteEntity, tags);
        } catch (com.natsu.lightbox.service.async.TaskSkippedException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("AI tag generation failed", ex);
        }
    }

    private boolean isAiEnabled() {
        if (aiConfigService != null) {
            return aiConfigService.isAiEnabled();
        }
        return aiProperties.isEnabled();
    }
}

