package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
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
class AsyncTaskWorkerTest {

    @Mock private AsyncTaskMapper asyncTaskMapper;
    @Mock private AsyncTaskHandler searchSyncHandler;

    private AsyncTaskProperties properties;
    private AsyncTaskWorker worker;

    @BeforeEach
    void setUp() {
        properties = new AsyncTaskProperties();
        properties.setMaxAttempts(3);
        properties.setRetryBackoff(Duration.ofMillis(100));
        properties.setLeaseDuration(Duration.ofSeconds(10));

        when(searchSyncHandler.type()).thenReturn(AsyncTaskType.NOTE_SEARCH_SYNC);
        worker = new AsyncTaskWorker(asyncTaskMapper, properties, List.of(searchSyncHandler));
    }

    @Test
    void shouldProcessClaimedTaskSuccessfully() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
            .id(1L)
            .taskType(AsyncTaskType.NOTE_SEARCH_SYNC.name())
            .aggregateType("NOTE")
            .aggregateId(10L)
            .userId(1L)
            .status(AsyncTaskStatus.PENDING.name())
            .attempts(0)
            .maxAttempts(3)
            .build();

        when(asyncTaskMapper.findClaimableTasks(any(), anyInt())).thenReturn(List.of(task));
        when(asyncTaskMapper.acquireLease(eq(1L), anyString(), any(), any())).thenReturn(1);

        int processed = worker.processBatch();

        assertThat(processed).isEqualTo(1);
        verify(searchSyncHandler).handle(task);
        verify(asyncTaskMapper).markSucceeded(eq(1L), anyString(), any());
    }

    @Test
    void shouldSkipTaskWhenLeaseAcquisitionFailsDueToConcurrentWorker() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
            .id(1L)
            .taskType(AsyncTaskType.NOTE_SEARCH_SYNC.name())
            .build();

        when(asyncTaskMapper.findClaimableTasks(any(), anyInt())).thenReturn(List.of(task));
        // Another instance acquired the lease first
        when(asyncTaskMapper.acquireLease(eq(1L), anyString(), any(), any())).thenReturn(0);

        int processed = worker.processBatch();

        assertThat(processed).isZero();
        verify(searchSyncHandler, never()).handle(any());
        verify(asyncTaskMapper, never()).markSucceeded(any(), any(), any());
    }

    @Test
    void shouldMarkRetryWaitWhenHandlerFailsBelowMaxAttempts() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
            .id(2L)
            .taskType(AsyncTaskType.NOTE_SEARCH_SYNC.name())
            .attempts(1)
            .maxAttempts(3)
            .build();

        when(asyncTaskMapper.acquireLease(eq(2L), anyString(), any(), any())).thenReturn(1);
        doThrow(new RuntimeException("Temporary search failure")).when(searchSyncHandler).handle(task);

        worker.processTask(task, LocalDateTime.now());

        ArgumentCaptor<Integer> attemptsCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(asyncTaskMapper).markRetryWait(
            eq(2L), anyString(), attemptsCaptor.capture(), any(), errorCaptor.capture(), any());

        assertThat(attemptsCaptor.getValue()).isEqualTo(2);
        assertThat(errorCaptor.getValue()).contains("Temporary search failure");
    }

    @Test
    void shouldMarkDeadWhenAttemptsExceedMaxAttempts() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
            .id(3L)
            .taskType(AsyncTaskType.NOTE_SEARCH_SYNC.name())
            .attempts(2)
            .maxAttempts(3)
            .build();

        when(asyncTaskMapper.acquireLease(eq(3L), anyString(), any(), any())).thenReturn(1);
        doThrow(new RuntimeException("Permanent failure")).when(searchSyncHandler).handle(task);

        worker.processTask(task, LocalDateTime.now());

        verify(asyncTaskMapper).markDead(eq(3L), anyString(), eq(3), eq("Permanent failure"), any());
        verify(asyncTaskMapper, never()).markRetryWait(any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void shouldMarkDeadWhenTaskTypeIsUnknown() {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
            .id(4L)
            .taskType("UNKNOWN_CUSTOM_TYPE")
            .attempts(0)
            .build();

        when(asyncTaskMapper.acquireLease(eq(4L), anyString(), any(), any())).thenReturn(1);

        worker.processTask(task, LocalDateTime.now());

        verify(asyncTaskMapper).markDead(eq(4L), anyString(), eq(1), eq("Unknown task type: UNKNOWN_CUSTOM_TYPE"), any());
    }
}
