package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AsyncTaskEnqueuerTest {

    @Mock private AsyncTaskMapper asyncTaskMapper;
    @Mock private AIPipelineService aiPipelineService;
    @Mock private DemoAccessPolicy demoAccessPolicy;

    private AsyncTaskProperties properties;
    private ObjectMapper objectMapper;
    private AsyncTaskEnqueuer enqueuer;

    @BeforeEach
    void setUp() {
        properties = new AsyncTaskProperties();
        objectMapper = new ObjectMapper().findAndRegisterModules();
        enqueuer = new AsyncTaskEnqueuer(
            asyncTaskMapper, aiPipelineService, demoAccessPolicy, properties, objectMapper);
    }

    @Test
    void shouldInsertNewTaskWhenNoPendingTaskExists() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);
        when(asyncTaskMapper.findPendingOrRetryWaitTask("NOTE", 100L, AsyncTaskType.NOTE_SEARCH_SYNC.name()))
            .thenReturn(null);

        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        note.setTitle("Hello World");
        note.setContentPlain("Some content");
        note.setUpdatedAt(LocalDateTime.now());

        enqueuer.enqueueSearchSync(note);

        ArgumentCaptor<AsyncTaskEntity> captor = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper).insert(captor.capture());
        AsyncTaskEntity inserted = captor.getValue();

        assertThat(inserted.getTaskType()).isEqualTo(AsyncTaskType.NOTE_SEARCH_SYNC.name());
        assertThat(inserted.getAggregateType()).isEqualTo("NOTE");
        assertThat(inserted.getAggregateId()).isEqualTo(100L);
        assertThat(inserted.getUserId()).isEqualTo(1L);
        assertThat(inserted.getStatus()).isEqualTo(AsyncTaskStatus.PENDING.name());
        assertThat(inserted.getAttempts()).isZero();
        assertThat(inserted.getMaxAttempts()).isEqualTo(5);
    }

    @Test
    void shouldMergeAndUpsertWhenPendingTaskAlreadyExists() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);

        AsyncTaskEntity existing = AsyncTaskEntity.builder()
            .id(42L)
            .taskType(AsyncTaskType.NOTE_SEARCH_SYNC.name())
            .aggregateType("NOTE")
            .aggregateId(100L)
            .userId(1L)
            .status(AsyncTaskStatus.RETRY_WAIT.name())
            .attempts(2)
            .lastError("timeout")
            .build();

        when(asyncTaskMapper.findPendingOrRetryWaitTask("NOTE", 100L, AsyncTaskType.NOTE_SEARCH_SYNC.name()))
            .thenReturn(existing);

        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);
        note.setTitle("Updated Title");
        note.setContentPlain("Updated content");

        enqueuer.enqueueSearchSync(note);

        verify(asyncTaskMapper, never()).insert(any(AsyncTaskEntity.class));
        verify(asyncTaskMapper).updateById(existing);
        assertThat(existing.getStatus()).isEqualTo(AsyncTaskStatus.PENDING.name());
        assertThat(existing.getAttempts()).isZero();
        assertThat(existing.getLastError()).isNull();
        assertThat(existing.getPayloadJson()).contains("Updated Title");
    }

    @Test
    void shouldSkipEnqueuingWhenInIsolatedWorkspace() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);

        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);

        enqueuer.enqueueSearchSync(note);
        enqueuer.enqueueSearchDelete(100L, 1L);
        enqueuer.enqueueAiPipeline(note);

        verify(asyncTaskMapper, never()).insert(any(AsyncTaskEntity.class));
        verify(asyncTaskMapper, never()).findPendingOrRetryWaitTask(any(), any(), any());
    }

    @Test
    void shouldEnqueueAiPipelineWithFingerprint() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);
        NoteEntity note = new NoteEntity();
        note.setId(200L);
        note.setUserId(2L);
        note.setTitle("AI Note");
        note.setContentPlain("AI content");

        when(aiPipelineService.fingerprint(note)).thenReturn("fp12345");
        when(asyncTaskMapper.findPendingOrRetryWaitTask("NOTE", 200L, AsyncTaskType.AI_PIPELINE.name()))
            .thenReturn(null);

        enqueuer.enqueueAiPipeline(note);

        ArgumentCaptor<AsyncTaskEntity> captor = ArgumentCaptor.forClass(AsyncTaskEntity.class);
        verify(asyncTaskMapper).insert(captor.capture());
        AsyncTaskEntity inserted = captor.getValue();

        assertThat(inserted.getTaskType()).isEqualTo(AsyncTaskType.AI_PIPELINE.name());
        assertThat(inserted.getFingerprint()).isEqualTo("fp12345");
        assertThat(inserted.getPayloadJson()).contains("fp12345");
    }
}
