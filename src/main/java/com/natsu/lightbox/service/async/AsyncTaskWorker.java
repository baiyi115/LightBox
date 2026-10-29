package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class AsyncTaskWorker {

    private final AsyncTaskMapper asyncTaskMapper;
    private final AsyncTaskProperties properties;
    private final AsyncTaskMqProperties mqProperties;
    private final Map<AsyncTaskType, AsyncTaskHandler> handlerMap;
    private final LightboxMetrics metrics;

    @Autowired
    public AsyncTaskWorker(AsyncTaskMapper asyncTaskMapper,
                           AsyncTaskProperties properties,
                           List<AsyncTaskHandler> handlers,
                           @Autowired(required = false) LightboxMetrics metrics,
                           @Autowired(required = false) AsyncTaskMqProperties mqProperties) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.properties = properties;
        this.mqProperties = mqProperties;
        this.handlerMap = new EnumMap<>(AsyncTaskType.class);
        for (AsyncTaskHandler handler : handlers) {
            handlerMap.put(handler.type(), handler);
        }
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
    }

    public AsyncTaskWorker(AsyncTaskMapper asyncTaskMapper,
                           AsyncTaskProperties properties,
                           List<AsyncTaskHandler> handlers) {
        this(asyncTaskMapper, properties, handlers, null, null);
    }

    @Scheduled(fixedDelayString = "${lightbox.async-task.poll-interval-ms:500}")
    public void pollAndProcess() {
        if (!properties.isEnabled()) {
            return;
        }
        // When the MQ bridge takes over exclusively, the Worker stays as the
        // disabled fallback; when both run, the lease arbitrates races.
        if (mqProperties != null && mqProperties.isEnabled() && mqProperties.isDisableWorkerWhenEnabled()) {
            return;
        }
        try {
            processBatch();
        } catch (Exception ex) {
            log.error("Error during async task polling", ex);
        }
    }

    public int processBatch() {
        LocalDateTime now = LocalDateTime.now();
        List<AsyncTaskEntity> claimable = asyncTaskMapper.findClaimableTasks(now, properties.getPollBatchSize());
        if (claimable == null || claimable.isEmpty()) {
            return 0;
        }

        int processed = 0;
        for (AsyncTaskEntity task : claimable) {
            // Earlier handlers may take longer than a lease. Each task needs a
            // fresh acquisition time instead of the timestamp of the whole batch.
            if (processTask(task, LocalDateTime.now())) {
                processed++;
            }
        }
        return processed;
    }

    public boolean processTask(AsyncTaskEntity task, LocalDateTime now) {
        String leaseToken = UUID.randomUUID().toString();
        LocalDateTime leasedUntil = now.plus(properties.getLeaseDuration());
        int acquired = asyncTaskMapper.acquireLease(task.getId(), leaseToken, leasedUntil, now);
        if (acquired == 0) {
            return false;
        }
        // The candidate may predate a committed merge. Execute only the claimed row.
        AsyncTaskEntity claimed = asyncTaskMapper.selectById(task.getId());
        if (claimed == null || !leaseToken.equals(claimed.getLeaseToken())) return false;
        boolean recovered = "RUNNING".equalsIgnoreCase(task.getStatus());
        task = claimed;
        if (recovered) {
            metrics.recordAsyncTaskLeaseRecovered();
        }

        AsyncTaskType taskType;
        try {
            taskType = AsyncTaskType.valueOf(task.getTaskType());
        } catch (Exception e) {
            log.error("Unknown task type {} for async task id={}", task.getTaskType(), task.getId());
            int updated = asyncTaskMapper.markDead(task.getId(), leaseToken,
                (task.getAttempts() == null ? 0 : task.getAttempts()) + 1,
                "Unknown task type: " + task.getTaskType(), LocalDateTime.now());
            metrics.recordAsyncTaskFailed(task.getTaskType());
            if (updated == 1) {
                metrics.recordAsyncTaskDead(task.getTaskType());
            }
            return true;
        }

        AsyncTaskHandler handler = handlerMap.get(taskType);
        if (handler == null) {
            log.error("No handler registered for task type {} (id={})", taskType, task.getId());
            int updated = asyncTaskMapper.markDead(task.getId(), leaseToken,
                (task.getAttempts() == null ? 0 : task.getAttempts()) + 1,
                "No handler registered for task type: " + taskType, LocalDateTime.now());
            metrics.recordAsyncTaskFailed(task.getTaskType());
            if (updated == 1) {
                metrics.recordAsyncTaskDead(task.getTaskType());
            }
            return true;
        }

        try {
            handler.handle(task);
            int updated = asyncTaskMapper.markSucceeded(task.getId(), leaseToken, LocalDateTime.now());
            if (updated == 1) {
                metrics.recordAsyncTaskSucceeded(taskType.name());
                log.debug("Async task id={} completed successfully", task.getId());
            } else {
                log.warn("Async task id={} finished after losing its lease; success was not persisted", task.getId());
            }
        } catch (TaskSkippedException ex) {
            asyncTaskMapper.markSkipped(task.getId(), leaseToken, ex.getMessage(), LocalDateTime.now());
        } catch (Exception ex) {
            metrics.recordAsyncTaskFailed(taskType.name());
            int attempts = (task.getAttempts() == null ? 0 : task.getAttempts()) + 1;
            int maxAttempts = task.getMaxAttempts() != null ? task.getMaxAttempts() : properties.getMaxAttempts();
            String errorMsg = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            if (errorMsg.length() > 1000) {
                errorMsg = errorMsg.substring(0, 1000);
            }

            if (attempts >= maxAttempts) {
                int updated = asyncTaskMapper.markDead(task.getId(), leaseToken, attempts, errorMsg, LocalDateTime.now());
                if (updated == 1) {
                    metrics.recordAsyncTaskDead(taskType.name());
                    log.error("Async task id={} reached max attempts ({}), marked DEAD. Error: {}",
                        task.getId(), maxAttempts, errorMsg);
                } else {
                    log.warn("Async task id={} lost its lease; DEAD status was not persisted", task.getId());
                }
            } else {
                long backoffMillis = properties.getRetryBackoff().toMillis() * (1L << (attempts - 1));
                LocalDateTime nextRun = LocalDateTime.now().plus(Duration.ofMillis(backoffMillis));
                int updated = asyncTaskMapper.markRetryWait(
                    task.getId(), leaseToken, attempts, nextRun, errorMsg, LocalDateTime.now());
                if (updated == 1) {
                    log.warn("Async task id={} failed (attempt {}/{}), retrying at {}. Error: {}",
                        task.getId(), attempts, maxAttempts, nextRun, errorMsg);
                } else {
                    log.warn("Async task id={} lost its lease; retry status was not persisted", task.getId());
                }
            }
        }
        return true;
    }
}
