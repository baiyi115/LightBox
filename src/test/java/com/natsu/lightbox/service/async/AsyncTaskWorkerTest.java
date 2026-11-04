package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AsyncTaskWorkerTest {

    @Mock
    private AsyncTaskMapper asyncTaskMapper;

    @Mock
    private AsyncTaskHandler summaryHandler;

    @Mock
    private LightboxMetrics metrics;

    private AsyncTaskProperties properties;
    private AsyncTaskWorker worker;

    @BeforeEach
    void setUp() {
        properties = new AsyncTaskProperties();
        properties.setMaxAttempts(3);
        properties.setRetryBackoff(Duration.ofMillis(100));
        properties.setLeaseDuration(Duration.ofSeconds(10));

        when(summaryHandler.type()).thenReturn(AsyncTaskType.AI_SUMMARY);
        worker = new AsyncTaskWorker(
                asyncTaskMapper,
                properties,
                List.of(summaryHandler),
                metrics,
                new com.natsu.lightbox.service.async.AsyncTaskMqProperties());
    }

    @Test
    void shouldProcessClaimedTaskSuccessfully() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
                .id(1L)
                .taskType(AsyncTaskType.AI_SUMMARY.name())
                .aggregateType("NOTE")
                .aggregateId(10L)
                .userId(1L)
                .status(AsyncTaskStatus.PENDING.name())
                .attempts(0)
                .maxAttempts(3)
                .build();

        when(asyncTaskMapper.findClaimableTasks(any(), anyInt())).thenReturn(List.of(task));
        claim(task);

        when(asyncTaskMapper.markSucceeded(eq(1L), anyString(), any())).thenReturn(1);
        int processed = worker.processBatch();

        assertThat(processed).isEqualTo(1);
        verify(summaryHandler).handle(task);
        verify(asyncTaskMapper).markSucceeded(eq(1L), anyString(), any());
        verify(metrics).recordAsyncTaskSucceeded(AsyncTaskType.AI_SUMMARY.name());
    }

    @Test
    void shouldSkipTaskWhenLeaseAcquisitionFailsDueToConcurrentWorker() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
                .id(1L)
                .taskType(AsyncTaskType.AI_SUMMARY.name())
                .build();

        when(asyncTaskMapper.findClaimableTasks(any(), anyInt())).thenReturn(List.of(task));
        // Another instance acquired the lease first
        when(asyncTaskMapper.acquireLease(eq(1L), anyString(), any(), any())).thenReturn(0);

        int processed = worker.processBatch();

        assertThat(processed).isZero();
        verify(summaryHandler, never()).handle(any());
        verify(asyncTaskMapper, never()).markSucceeded(any(), any(), any());
    }

    @Test
    void shouldMarkRetryWaitWhenHandlerFailsBelowMaxAttempts() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
                .id(2L)
                .taskType(AsyncTaskType.AI_SUMMARY.name())
                .attempts(1)
                .maxAttempts(3)
                .build();

        claim(task);
        doThrow(new RuntimeException("Temporary AI failure"))
                .when(summaryHandler)
                .handle(task);

        worker.processTask(task, LocalDateTime.now());

        ArgumentCaptor<Integer> attemptsCaptor = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<String> errorCaptor = ArgumentCaptor.forClass(String.class);
        verify(asyncTaskMapper)
                .markRetryWait(eq(2L), anyString(), attemptsCaptor.capture(), any(), errorCaptor.capture(), any());

        assertThat(attemptsCaptor.getValue()).isEqualTo(2);
        assertThat(errorCaptor.getValue()).contains("Temporary AI failure");
    }

    @Test
    void shouldMarkDeadWhenAttemptsExceedMaxAttempts() throws Exception {
        AsyncTaskEntity task = AsyncTaskEntity.builder()
                .id(3L)
                .taskType(AsyncTaskType.AI_SUMMARY.name())
                .attempts(2)
                .maxAttempts(3)
                .build();

        claim(task);
        doThrow(new RuntimeException("Permanent failure")).when(summaryHandler).handle(task);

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

        claim(task);

        worker.processTask(task, LocalDateTime.now());

        verify(asyncTaskMapper)
                .markDead(eq(4L), anyString(), eq(1), eq("Unknown task type: UNKNOWN_CUSTOM_TYPE"), any());
    }

    @Test
    void batchMustStartEachLeaseWhenThatTaskIsActuallyAcquired() throws Exception {
        AsyncTaskEntity first = task(10L, 0);
        AsyncTaskEntity second = task(11L, 0);
        LocalDateTime batchStart = LocalDateTime.of(2026, 10, 27, 12, 0);
        LocalDateTime afterSlowTask = batchStart.plusSeconds(30);
        AtomicReference<LocalDateTime> clock = new AtomicReference<>(batchStart);
        when(asyncTaskMapper.findClaimableTasks(any(), anyInt())).thenReturn(List.of(first, second));
        claim(first);
        claim(second);
        doAnswer(invocation -> {
                    clock.set(afterSlowTask);
                    return null;
                })
                .when(summaryHandler)
                .handle(first);

        try (MockedStatic<LocalDateTime> time = mockStatic(LocalDateTime.class, CALLS_REAL_METHODS)) {
            time.when(LocalDateTime::now).thenAnswer(invocation -> clock.get());
            assertThat(worker.processBatch()).isEqualTo(2);
        }

        ArgumentCaptor<LocalDateTime> deadlines = ArgumentCaptor.forClass(LocalDateTime.class);
        ArgumentCaptor<LocalDateTime> acquiredAt = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(asyncTaskMapper, times(2)).acquireLease(any(), anyString(), deadlines.capture(), acquiredAt.capture());
        assertThat(acquiredAt.getAllValues()).containsExactly(batchStart, afterSlowTask);
        assertThat(deadlines.getAllValues())
                .containsExactly(
                        batchStart.plus(properties.getLeaseDuration()),
                        afterSlowTask.plus(properties.getLeaseDuration()));
    }

    @Test
    void lostLeaseMustNotIncrementPersistedSuccessCounter() throws Exception {
        AsyncTaskEntity task = task(12L, 0);
        claim(task);
        when(asyncTaskMapper.markSucceeded(eq(12L), anyString(), any())).thenReturn(0);

        worker.processTask(task, LocalDateTime.now());

        verify(summaryHandler).handle(task);
        verify(metrics, never()).recordAsyncTaskSucceeded(anyString());
    }

    @Test
    void lostLeaseMustNotIncrementDeadCounterAfterHandlerFailure() throws Exception {
        AsyncTaskEntity task = task(13L, 2);
        claim(task);
        doThrow(new RuntimeException("Failed after lease was replaced"))
                .when(summaryHandler)
                .handle(task);
        when(asyncTaskMapper.markDead(eq(13L), anyString(), eq(3), anyString(), any()))
                .thenReturn(0);

        worker.processTask(task, LocalDateTime.now());

        verify(metrics).recordAsyncTaskFailed(AsyncTaskType.AI_SUMMARY.name());
        verify(metrics, never()).recordAsyncTaskDead(anyString());
    }

    @Test
    void successfulDeadTransitionMustIncrementDeadCounter() throws Exception {
        AsyncTaskEntity task = task(14L, 2);
        claim(task);
        doThrow(new RuntimeException("Permanent failure")).when(summaryHandler).handle(task);
        when(asyncTaskMapper.markDead(eq(14L), anyString(), eq(3), anyString(), any()))
                .thenReturn(1);

        worker.processTask(task, LocalDateTime.now());

        verify(metrics).recordAsyncTaskDead(AsyncTaskType.AI_SUMMARY.name());
    }

    @Test
    void unknownTaskWithLostLeaseMustNotIncrementDeadCounter() {
        AsyncTaskEntity task = task(15L, 0);
        task.setTaskType("UNKNOWN");
        claim(task);

        worker.processTask(task, LocalDateTime.now());

        verify(metrics).recordAsyncTaskFailed("UNKNOWN");
        verify(metrics, never()).recordAsyncTaskDead(anyString());
    }

    private void claim(AsyncTaskEntity task) {
        when(asyncTaskMapper.acquireLease(eq(task.getId()), anyString(), any(), any()))
                .thenAnswer(call -> {
                    task.setLeaseToken(call.getArgument(1));
                    return 1;
                });
        when(asyncTaskMapper.selectById(task.getId())).thenReturn(task);
    }

    @Test
    void skipsMustRemainDistinctFromSuccess() throws Exception {
        var task = task(20L, 0);
        claim(task);
        doThrow(new TaskSkippedException("Superseded")).when(summaryHandler).handle(task);
        worker.processTask(task, LocalDateTime.now());
        verify(asyncTaskMapper).markSkipped(eq(20L), anyString(), eq("Superseded"), any());
        verify(asyncTaskMapper, never()).markSucceeded(any(), any(), any());
        verify(asyncTaskMapper, never()).markRetryWait(any(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void mustExecuteLatestPayloadAfterClaimInsteadOfStaleCandidate() throws Exception {
        var candidate = task(21L, 0);
        candidate.setPayloadJson("old");
        var merged = task(21L, 0);
        merged.setPayloadJson("new");
        claim(merged);
        worker.processTask(candidate, LocalDateTime.now());
        verify(summaryHandler).handle(merged);
        verify(summaryHandler, never()).handle(candidate);
    }

    private AsyncTaskEntity task(Long id, int attempts) {
        return AsyncTaskEntity.builder()
                .id(id)
                .taskType(AsyncTaskType.AI_SUMMARY.name())
                .status(AsyncTaskStatus.PENDING.name())
                .attempts(attempts)
                .maxAttempts(3)
                .build();
    }
}
