package com.natsu.lightbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.search.NoteDocument;
import java.time.LocalDateTime;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SearchIndexMaintenanceServiceTest {

    @Mock
    private NoteMapper noteMapper;
    @Mock
    private NoteSearchService noteSearchService;
    @Mock
    private AIPipelineService aiPipelineService;
    @Mock
    private EmbeddingService embeddingService;

    private SearchIndexMaintenanceService service;

    @BeforeEach
    void setUp() {
        service = new SearchIndexMaintenanceService(
            noteMapper, noteSearchService, aiPipelineService, embeddingService);
    }

    @Test
    void repairUserIndexShouldSyncActiveNotesAndRemoveDeletedNotes() {
        NoteEntity active = note(100L, 1L, "JWT notes", null);
        NoteEntity deleted = note(200L, 1L, "Deleted", LocalDateTime.now());
        when(noteMapper.selectList(any())).thenReturn(List.of(active), List.of(deleted));

        var response = service.repairUserIndex(1L, false);

        ArgumentCaptor<List<NoteDocument>> captor = ArgumentCaptor.forClass(List.class);
        verify(noteSearchService).syncBatch(captor.capture());
        Assertions.assertThat(captor.getValue())
            .singleElement()
            .satisfies(document -> {
                Assertions.assertThat(document.getId()).isEqualTo("1_100");
                Assertions.assertThat(document.getNoteId()).isEqualTo(100L);
                Assertions.assertThat(document.getUserId()).isEqualTo(1L);
                Assertions.assertThat(document.getTitle()).isEqualTo("JWT notes");
            });
        verify(noteSearchService).delete(200L, 1L);
        verify(embeddingService).deleteChunks(200L, 1L);
        verify(aiPipelineService, never()).afterNoteSaved(any());
        Assertions.assertThat(response.getIndexedNotes()).isEqualTo(1);
        Assertions.assertThat(response.getRemovedDeletedNotes()).isEqualTo(1);
        Assertions.assertThat(response.getAiPipelineQueuedNotes()).isZero();
        Assertions.assertThat(response.isAiRebuildRequested()).isFalse();
    }

    @Test
    void repairUserIndexShouldQueueAiPipelineWhenRequested() {
        NoteEntity first = note(100L, 1L, "First", null);
        NoteEntity second = note(101L, 1L, "Second", null);
        when(noteMapper.selectList(any())).thenReturn(List.of(first, second), List.of());

        var response = service.repairUserIndex(1L, true);

        verify(aiPipelineService).afterNoteSaved(first);
        verify(aiPipelineService).afterNoteSaved(second);
        Assertions.assertThat(response.getIndexedNotes()).isEqualTo(2);
        Assertions.assertThat(response.getRemovedDeletedNotes()).isZero();
        Assertions.assertThat(response.getAiPipelineQueuedNotes()).isEqualTo(2);
        Assertions.assertThat(response.isAiRebuildRequested()).isTrue();
    }

    private NoteEntity note(Long noteId, Long userId, String title, LocalDateTime deletedAt) {
        NoteEntity note = new NoteEntity();
        note.setId(noteId);
        note.setUserId(userId);
        note.setTitle(title);
        note.setContentPlain("content");
        note.setPinned(false);
        note.setUpdatedAt(LocalDateTime.now());
        note.setDeletedAt(deletedAt);
        return note;
    }
}
