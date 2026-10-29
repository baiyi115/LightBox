package com.natsu.lightbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSummaryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiSummaryServiceTest {

    @Mock
    private AiClient aiClient;
    @Mock
    private NoteMapper noteMapper;

    private AiProperties aiProperties;
    private AiSummaryService aiSummaryService;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiSummaryService = new AiSummaryService(aiClient, aiProperties, noteMapper);
    }

    @Test
    void generateSummaryShouldOnlyPatchSummaryWhenContentStillMatches() {
        NoteEntity note = buildNote();
        when(aiClient.summarize("Title", "Current content")).thenReturn("Short summary");
        when(noteMapper.update(isNull(), any())).thenReturn(1);

        aiSummaryService.generateSummary(note);

        verify(noteMapper, never()).updateById(any(NoteEntity.class));
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> wrapperCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(noteMapper).update(isNull(), wrapperCaptor.capture());
        @SuppressWarnings("unchecked")
        UpdateWrapper<NoteEntity> wrapper = (UpdateWrapper<NoteEntity>) wrapperCaptor.getValue();
        org.assertj.core.api.Assertions.assertThat(wrapper.getSqlSet()).contains("summary");
        org.assertj.core.api.Assertions.assertThat(wrapper.getSqlSegment())
            .contains("id", "user_id", "title", "content_plain", "deleted_at IS NULL");
    }

    @Test
    void generateSummaryShouldSkipWhenAiDisabled() {
        aiProperties.setEnabled(false);

        aiSummaryService.generateSummary(buildNote());

        verify(aiClient, never()).summarize(any(), any());
        verify(noteMapper, never()).update(any(), any());
        verify(noteMapper, never()).updateById(any(NoteEntity.class));
    }

    @Test
    void providerFailureMustReachOutboxWithoutSuccessWrites() {
        when(aiClient.summarize(any(), any())).thenThrow(new IllegalStateException("provider unavailable"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiSummaryService.generateSummary(buildNote()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("generation failed");
        verify(noteMapper, never()).update(any(), any());
    }

    @Test
    void emptyProviderResponseMustNotBecomeSuccessfulGeneration() {
        when(aiClient.summarize(any(), any())).thenReturn("  ");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiSummaryService.generateSummary(buildNote()))
            .isInstanceOf(IllegalStateException.class);
        verify(noteMapper, never()).update(any(), any());
    }

    @Test
    void staleSourceMustBeRecordedAsSkipped() {
        when(aiClient.summarize(any(), any())).thenReturn("summary");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> aiSummaryService.generateSummary(buildNote()))
            .isInstanceOf(com.natsu.lightbox.service.async.TaskSkippedException.class);
    }

    private NoteEntity buildNote() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        note.setTitle("Title");
        note.setContentPlain("Current content");
        return note;
    }
}
