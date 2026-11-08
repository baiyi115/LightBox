package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AsyncTaskEnqueuerTest {

    @Mock
    private AsyncTaskMapper asyncTaskMapper;

    @Mock
    private DemoAccessPolicy demoAccessPolicy;

    @Mock
    private AiConfigService aiConfigService;

    @Mock
    private EmbeddingClient embeddings;

    @Mock
    private AsyncTaskMqProducer mqProducer;

    private AsyncTaskProperties properties;
    private AiProperties aiProperties;
    private AsyncTaskEnqueuer enqueuer;

    @BeforeEach
    void setUp() {
        properties = new AsyncTaskProperties();
        properties.setNoteAiDebounce(Duration.ofSeconds(60));
        aiProperties = new AiProperties();
        enqueuer = new AsyncTaskEnqueuer(
                asyncTaskMapper,
                demoAccessPolicy,
                properties,
                aiConfigService,
                aiProperties,
                embeddings,
                null,
                mqProducer);
    }

    @Test
    void isolatedWorkspaceEnqueuesNothing() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);

        enqueuer.enqueueNoteAiTasks(note());

        verifyNoInteractions(asyncTaskMapper, aiConfigService, embeddings, mqProducer);
    }

    @Test
    void contentChangeQueuesSummaryAndVectorAfterTheDebounceWindow() {
        when(aiConfigService.isAiEnabled()).thenReturn(true);
        when(embeddings.isAvailable()).thenReturn(true);
        when(embeddings.indexSignature()).thenReturn("embed-v1");
        NoteEntity note = note();
        LocalDateTime before = LocalDateTime.now();

        enqueuer.enqueueNoteAiTasks(note);

        ArgumentCaptor<AsyncTaskEntity> inserted = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper, times(2)).insert(inserted.capture());
        List<AsyncTaskEntity> rows = inserted.getAllValues();
        assertThat(rows).extracting(AsyncTaskEntity::getTaskType).containsExactly("AI_SUMMARY", "VECTOR_INDEX");
        assertThat(rows.get(0).getFingerprint()).isEqualTo(ContentFingerprint.of(note));
        assertThat(rows.get(1).getFingerprint()).isEqualTo("embed-v1");
        assertThat(rows).allSatisfy(row -> assertThat(row.getNextRunAt()).isAfterOrEqualTo(before.plusSeconds(60)));
        verify(mqProducer, times(2)).notifyTaskCommitted(any(), eq(Duration.ofSeconds(60)));
        // Both task types are looked up in one query, not one per type.
        verify(asyncTaskMapper).findPendingOrRetryWaitTasks("NOTE", 10L, List.of("AI_SUMMARY", "VECTOR_INDEX"));
    }

    @Test
    void autoTaggingAddsATagTaskOnlyWhenEnabled() {
        when(aiConfigService.isAiEnabled()).thenReturn(true);
        aiProperties.setAutoApplyTagsEnabled(true);

        enqueuer.enqueueNoteAiTasks(note());

        ArgumentCaptor<AsyncTaskEntity> inserted = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper, times(2)).insert(inserted.capture());
        assertThat(inserted.getAllValues())
                .extracting(AsyncTaskEntity::getTaskType)
                .containsExactly("AI_SUMMARY", "AI_TAGS");
    }

    @Test
    void disabledAiAndEmbeddingQueueNoRowsThatWouldOnlyBeSkipped() {
        enqueuer.enqueueNoteAiTasks(note());

        verify(asyncTaskMapper, never()).insert(any(AsyncTaskEntity.class));
    }

    @Test
    void autosaveMergesIntoTheWaitingRowAndPushesItsRunTimeBack() {
        when(aiConfigService.isAiEnabled()).thenReturn(true);
        when(asyncTaskMapper.findPendingOrRetryWaitTasks(eq("NOTE"), eq(10L), any()))
                .thenReturn(List.of(
                        AsyncTaskEntity.builder().id(5L).taskType("AI_SUMMARY").build()));
        when(asyncTaskMapper.mergePending(eq(5L), any(), any(), any(), any())).thenReturn(1);
        LocalDateTime before = LocalDateTime.now();

        enqueuer.enqueueNoteAiTasks(note());

        ArgumentCaptor<LocalDateTime> runAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(asyncTaskMapper)
                .mergePending(eq(5L), eq("{}"), eq(ContentFingerprint.of(note())), runAt.capture(), any());
        assertThat(runAt.getValue()).isAfterOrEqualTo(before.plusSeconds(60));
        verify(asyncTaskMapper, never()).insert(any(AsyncTaskEntity.class));
    }

    @Test
    void regenerateRunsNowAndMarksThePayloadAsForced() {
        LocalDateTime before = LocalDateTime.now();

        enqueuer.enqueueSummaryNow(note());

        ArgumentCaptor<AsyncTaskEntity> inserted = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getTaskType()).isEqualTo("AI_SUMMARY");
        assertThat(inserted.getValue().getPayloadJson()).isEqualTo(AsyncTaskEnqueuer.FORCE_PAYLOAD);
        assertThat(inserted.getValue().getNextRunAt()).isBefore(before.plusSeconds(1));
    }

    @Test
    void mergeLosingToLeaseMustInsertNewTaskInsteadOfLosingNewPayload() {
        var existing = AsyncTaskEntity.builder().id(1L).build();
        when(asyncTaskMapper.findPendingOrRetryWaitTask("NOTE", 10L, "AI_SUMMARY"))
                .thenReturn(existing);
        when(asyncTaskMapper.mergePending(eq(1L), any(), any(), any(), any())).thenReturn(0);

        enqueuer.enqueue(AsyncTaskType.AI_SUMMARY, "NOTE", 10L, 1L, "{\"v\":2}", "new fingerprint");

        var inserted = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getPayloadJson()).isEqualTo("{\"v\":2}");
        assertThat(inserted.getValue().getStatus()).isEqualTo("PENDING");
    }

    private static NoteEntity note() {
        NoteEntity note = new NoteEntity();
        note.setId(10L);
        note.setUserId(1L);
        note.setTitle("AI Note");
        note.setContentPlain("AI content");
        return note;
    }
}
