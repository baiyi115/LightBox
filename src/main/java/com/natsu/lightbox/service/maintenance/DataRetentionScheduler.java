package com.natsu.lightbox.service.maintenance;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.service.async.AsyncTaskStatus;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tables that only grow: the transactional outbox and the operation audit log.
 * Both are deleted in bounded batches so a first run on a large table does not
 * hold a long transaction or bloat the undo log.
 */
@Slf4j
@Component
public class DataRetentionScheduler {

    private static final int BATCH_SIZE = 5000;
    private static final int MAX_BATCHES = 20;

    private static final List<String> FINISHED_STATUSES = List.of(
        AsyncTaskStatus.SUCCEEDED.name(), AsyncTaskStatus.SKIPPED.name());

    private final AsyncTaskMapper asyncTaskMapper;
    private final OperationLogMapper operationLogMapper;
    private final RetentionProperties properties;

    public DataRetentionScheduler(AsyncTaskMapper asyncTaskMapper,
                                  OperationLogMapper operationLogMapper,
                                  RetentionProperties properties) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.operationLogMapper = operationLogMapper;
        this.properties = properties;
    }

    @Scheduled(cron = "0 40 3 * * *")
    public void purgeFinishedTasks() {
        purgeTasks(FINISHED_STATUSES, properties.getAsyncTaskDays(), "finished");
    }

    @Scheduled(cron = "0 50 3 * * *")
    public void purgeDeadTasks() {
        purgeTasks(List.of(AsyncTaskStatus.DEAD.name()), properties.getAsyncTaskFailureDays(), "dead");
    }

    @Scheduled(cron = "0 0 4 * * *")
    public void purgeOperationLogs() {
        LocalDateTime cutoff = cutoff(properties.getOperationLogDays());
        int deleted = 0;
        int batch;
        do {
            batch = operationLogMapper.delete(new LambdaQueryWrapper<OperationLogEntity>()
                .lt(OperationLogEntity::getCreatedAt, cutoff)
                .last("LIMIT " + BATCH_SIZE));
            deleted += batch;
        } while (batch == BATCH_SIZE && deleted < BATCH_SIZE * MAX_BATCHES);
        if (deleted > 0) {
            log.info("Purged {} operation log rows created before {}", deleted, cutoff);
        }
    }

    private void purgeTasks(List<String> statuses, int retentionDays, String label) {
        LocalDateTime cutoff = cutoff(retentionDays);
        int deleted = 0;
        int batch;
        do {
            batch = asyncTaskMapper.delete(new LambdaQueryWrapper<AsyncTaskEntity>()
                .in(AsyncTaskEntity::getStatus, statuses)
                .lt(AsyncTaskEntity::getUpdatedAt, cutoff)
                .last("LIMIT " + BATCH_SIZE));
            deleted += batch;
        } while (batch == BATCH_SIZE && deleted < BATCH_SIZE * MAX_BATCHES);
        if (deleted > 0) {
            log.info("Purged {} {} async tasks updated before {}", deleted, label, cutoff);
        }
    }

    private static LocalDateTime cutoff(int retentionDays) {
        return LocalDateTime.now().minusDays(Math.max(1, retentionDays));
    }
}
