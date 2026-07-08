package com.natsu.lightbox.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.mq.AiTagMessageProducer;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class AiTagServiceTest {

    @Test
    void shouldSendMqMessageWhenProducerExists() {
        AiTagMessageProducer producer = mock(AiTagMessageProducer.class);
        ObjectProvider<AiTagMessageProducer> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(producer);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setAutoApplyTagsEnabled(true);

        AiTagService service = new AiTagService(
            provider, mock(AiClient.class), mock(TagService.class), Runnable::run, aiProperties);

        service.sendRecommendationTask(buildNote());

        verify(producer).sendQuietly(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void shouldApplyTagsDirectlyWhenMqDisabledAndAiEnabled() {
        ObjectProvider<AiTagMessageProducer> provider = mock(ObjectProvider.class);
        AiClient aiClient = mock(AiClient.class);
        TagService tagService = mock(TagService.class);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiProperties.setAutoApplyTagsEnabled(true);
        Executor directExecutor = Runnable::run;

        when(aiClient.recommendTags("Spring Boot", "search and ai"))
            .thenReturn(List.of("Java", "Spring Boot", "Elasticsearch"));

        AiTagService service = new AiTagService(provider, aiClient, tagService, directExecutor, aiProperties);
        service.sendRecommendationTask(buildNote());

        verify(tagService).applyRecommendedTags(10L, 1L, List.of("Java", "Spring Boot", "Elasticsearch"));
    }

    @Test
    void shouldSkipWhenAutoApplyTagsDisabled() {
        ObjectProvider<AiTagMessageProducer> provider = mock(ObjectProvider.class);
        AiClient aiClient = mock(AiClient.class);
        TagService tagService = mock(TagService.class);
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);

        AiTagService service = new AiTagService(provider, aiClient, tagService, Runnable::run, aiProperties);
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
