package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSummaryService;
import com.natsu.lightbox.service.ai.AiTagService;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class NoteAiHandlersTest {

    private final NoteMapper notes = mock(NoteMapper.class);
    private final AiConfigService config = mock(AiConfigService.class);
    private final AiSummaryService summaries = mock(AiSummaryService.class);
    private final AiTagService tags = mock(AiTagService.class);
    private final VectorSearchService vectors = mock(VectorSearchService.class);
    private final EmbeddingClient embeddings = mock(EmbeddingClient.class);
    private final AiProperties aiProperties = new AiProperties();
    private final NoteTaskGuard guard = new NoteTaskGuard(notes, config);
    private final NoteSummaryHandler summaryHandler = new NoteSummaryHandler(guard, summaries, new ObjectMapper());
    private final NoteTagHandler tagHandler = new NoteTagHandler(guard, tags, aiProperties);
    private final VectorIndexHandler vectorHandler = new VectorIndexHandler(guard, vectors, embeddings);

    private NoteEntity note;

    @BeforeEach
    void setUp() {
        note = new NoteEntity();
        note.setId(10L);
        note.setUserId(1L);
        note.setTitle("Title");
        note.setContentPlain("Body");
        when(notes.selectById(10L)).thenReturn(note);
        when(config.isAiEnabled()).thenReturn(true);
    }

    @Test
    void summaryRunsForTheContentItWasQueuedFor() {
        summaryHandler.handle(task(ContentFingerprint.of(note), "{}"));

        verify(summaries).generateSummary(note);
    }

    @Test
    void supersededContentIsSkippedWithoutAModelCall() {
        assertThatThrownBy(() -> summaryHandler.handle(task("older-fingerprint", "{}")))
                .isInstanceOf(TaskSkippedException.class);
        verify(summaries, never()).generateSummary(any());
    }

    @Test
    void currentSummaryIsSkippedUnlessTheUserForcedIt() {
        note.setSummary("already there");
        note.setSummaryFingerprint(ContentFingerprint.of(note));

        assertThatThrownBy(() -> summaryHandler.handle(task(ContentFingerprint.of(note), "{}")))
                .isInstanceOf(TaskSkippedException.class);
        // MySQL hands JSON columns back re-serialised, with spaces.
        summaryHandler.handle(task(ContentFingerprint.of(note), "{\"force\": true}"));
        verify(summaries).generateSummary(note);
    }

    @Test
    void trashedOrForeignNotesAreSkipped() {
        note.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> summaryHandler.handle(task(null, "{}"))).isInstanceOf(TaskSkippedException.class);
        note.setDeletedAt(null);
        note.setUserId(2L);
        assertThatThrownBy(() -> tagHandler.handle(task(null, "{}"))).isInstanceOf(TaskSkippedException.class);
        verify(summaries, never()).generateSummary(any());
        verify(tags, never()).applyRecommendedTags(any());
    }

    @Test
    void disabledAiOrEmptyNotesAreSkipped() {
        when(config.isAiEnabled()).thenReturn(false);
        assertThatThrownBy(() -> summaryHandler.handle(task(null, "{}"))).isInstanceOf(TaskSkippedException.class);
        when(config.isAiEnabled()).thenReturn(true);
        note.setTitle(" ");
        note.setContentPlain("");
        assertThatThrownBy(() -> summaryHandler.handle(task(null, "{}"))).isInstanceOf(TaskSkippedException.class);
    }

    @Test
    void tagTaskQueuedBeforeAutoTaggingWasTurnedOffIsSkipped() {
        assertThatThrownBy(() -> tagHandler.handle(task(null, "{}"))).isInstanceOf(TaskSkippedException.class);
        aiProperties.setAutoApplyTagsEnabled(true);
        tagHandler.handle(task(null, "{}"));
        verify(tags).applyRecommendedTags(note);
    }

    @Test
    void vectorTaskForAnotherEmbeddingModelIsSkipped() {
        when(vectors.isAvailable()).thenReturn(true);
        when(embeddings.indexSignature()).thenReturn("model-b");

        assertThatThrownBy(() -> vectorHandler.handle(task("model-a", "{}"))).isInstanceOf(TaskSkippedException.class);
        vectorHandler.handle(task("model-b", "{}"));
        verify(vectors).indexNote(1L, 10L, "Title", "Body");
    }

    private static AsyncTaskEntity task(String fingerprint, String payload) {
        return AsyncTaskEntity.builder()
                .id(1L)
                .aggregateType("NOTE")
                .aggregateId(10L)
                .userId(1L)
                .fingerprint(fingerprint)
                .payloadJson(payload)
                .build();
    }
}
