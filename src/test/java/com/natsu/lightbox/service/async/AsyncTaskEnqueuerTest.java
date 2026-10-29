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
    void shouldSkipEnqueuingWhenInIsolatedWorkspace() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);

        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setUserId(1L);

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

    @Test
    void mergeLosingToLeaseMustInsertNewTaskInsteadOfLosingNewPayload() {
        var existing=AsyncTaskEntity.builder().id(1L).build();
        when(asyncTaskMapper.findPendingOrRetryWaitTask("NOTE",10L,"AI_PIPELINE")).thenReturn(existing);
        when(asyncTaskMapper.mergePending(org.mockito.ArgumentMatchers.eq(1L),any(),any(),any())).thenReturn(0);
        enqueuer.enqueue(AsyncTaskType.AI_PIPELINE,"NOTE",10L,1L,"new payload","new fingerprint");
        var inserted=ArgumentCaptor.forClass(AsyncTaskEntity.class); verify(asyncTaskMapper).insert(inserted.capture());
        assertThat(inserted.getValue().getPayloadJson()).isEqualTo("new payload");
        assertThat(inserted.getValue().getStatus()).isEqualTo("PENDING");
    }
}
