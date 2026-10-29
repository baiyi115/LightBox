package com.natsu.lightbox.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiTagService;
import com.natsu.lightbox.service.TagService;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class AiTagServiceTest {

    @Test
    void shouldApplyTagsSynchronouslySoFailureReachesOutbox() {
        AiClient aiClient = mock(AiClient.class);
        TagService tagService = mock(TagService.class);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiProperties.setAutoApplyTagsEnabled(true);
        Executor directExecutor = Runnable::run;

        when(aiClient.recommendTags("Spring Boot", "search and ai"))
            .thenReturn(List.of("Java", "Spring Boot", "Redis"));

        AiTagService service = new AiTagService(aiClient, tagService, directExecutor, aiProperties);
        service.sendRecommendationTask(buildNote());

        verify(tagService).applyRecommendedTagsForVersion(org.mockito.ArgumentMatchers.any(NoteEntity.class), org.mockito.ArgumentMatchers.eq(List.of("Java", "Spring Boot", "Redis")));
    }

    @Test
    void shouldSkipWhenAutoApplyTagsDisabled() {
        AiClient aiClient = mock(AiClient.class);
        TagService tagService = mock(TagService.class);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);

        AiTagService service = new AiTagService(aiClient, tagService, Runnable::run, aiProperties);
        service.sendRecommendationTask(buildNote());

        org.mockito.Mockito.verifyNoInteractions(aiClient, tagService);
    }

    @Test
    void shouldSkipWhenAiDisabled() {
        AiClient aiClient = mock(AiClient.class);
        TagService tagService = mock(TagService.class);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setAutoApplyTagsEnabled(true);

        AiTagService service = new AiTagService(aiClient, tagService, Runnable::run, aiProperties);
        service.sendRecommendationTask(buildNote());

        org.mockito.Mockito.verifyNoInteractions(aiClient, tagService);
    }

    private NoteEntity buildNote() {
        NoteEntity note = new NoteEntity();
        note.setId(10L);
        note.setUserId(1L);
        note.setTitle("Spring Boot");
        note.setContentPlain("search and ai");
        return note;
    }
}
