package com.natsu.lightbox.service.ai.mq;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.TagService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiTagMessageConsumerTest {

    @Mock
    private AiClient aiClient;
    @Mock
    private TagService tagService;

    @Test
    void onMessageShouldApplyRecommendedTags() {
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiProperties.setAutoApplyTagsEnabled(true);
        AiTagMessageConsumer consumer = new AiTagMessageConsumer(aiClient, tagService, aiProperties);
        AiTagMessage message = new AiTagMessage();
        message.setNoteId(10L);
        message.setUserId(1L);
        message.setTitle("Spring Boot");
        message.setContentPlain("search and ai");

        when(aiClient.recommendTags("Spring Boot", "search and ai"))
            .thenReturn(List.of("Java", "Spring Boot", "Elasticsearch"));

        consumer.onMessage(message);

        verify(tagService).applyRecommendedTags(10L, 1L, List.of("Java", "Spring Boot", "Elasticsearch"));
    }

    @Test
    void onMessageShouldSkipWhenAutoApplyTagsDisabled() {
        AiProperties aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        AiTagMessageConsumer consumer = new AiTagMessageConsumer(aiClient, tagService, aiProperties);

        AiTagMessage message = new AiTagMessage();
        message.setNoteId(10L);
        consumer.onMessage(message);

        verifyNoInteractions(aiClient, tagService);
    }
}

