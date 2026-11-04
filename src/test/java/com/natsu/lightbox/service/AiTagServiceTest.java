package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiRateLimiter;
import com.natsu.lightbox.service.ai.AiTagService;
import com.natsu.lightbox.service.async.TaskSkippedException;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiTagServiceTest {

    private final AiClient aiClient = mock(AiClient.class);
    private final TagService tagService = mock(TagService.class);
    private final AiTagService service = new AiTagService(aiClient, mock(AiRateLimiter.class), tagService);

    @Test
    void shouldApplyTagsSynchronouslySoFailureReachesOutbox() {
        when(aiClient.recommendTags("Spring Boot", "search and ai"))
                .thenReturn(List.of("Java", "Spring Boot", "Redis"));

        service.applyRecommendedTags(buildNote());

        verify(tagService)
                .applyRecommendedTagsForVersion(any(NoteEntity.class), eq(List.of("Java", "Spring Boot", "Redis")));
    }

    @Test
    void providerFailurePropagatesForRetry() {
        when(aiClient.recommendTags(any(), any())).thenThrow(new IllegalStateException("provider down"));

        assertThatThrownBy(() -> service.applyRecommendedTags(buildNote()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tag generation failed");
        verifyNoInteractions(tagService);
    }

    @Test
    void emptyRecommendationIsASkipNotASuccess() {
        when(aiClient.recommendTags(any(), any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.applyRecommendedTags(buildNote())).isInstanceOf(TaskSkippedException.class);
        verifyNoInteractions(tagService);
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
