package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Consumes task notifications and drives the same lease-based
 * {@link AsyncTaskWorker#processTask} path the polling Worker uses.
 *
 * Idempotency is NOT a consumer-side dedup table: it is the database lease.
 * acquireLease only succeeds when the row is PENDING/RETRY_WAIT with a due
 * next_run_at (or a RUNNING row whose lease expired), so a duplicate
 * delivery or a Worker race can acquire only one valid lease. A redelivery
 * after success fails to acquire the lease and is dropped. A handler that
 * outlives its lease can still overlap with a new owner: there is no heartbeat
 * or cancellation fence for external side effects. Delivery is at-least-once;
 * handlers must make their side effects idempotent across retries.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "lightbox.async-task.mq.enabled", havingValue = "true")
@RocketMQMessageListener(
    // The registrar resolves annotation placeholders against the Environment
    // when the listener container starts (SmartLifecycle phase), so this can
    // mirror the same property the starter's RocketMQProperties uses —
    // including values injected by DynamicPropertySource in tests.
    nameServer = "${rocketmq.name-server:}",
    topic = "${lightbox.async-task.mq.topic:lightbox-async-task}",
    consumerGroup = "${lightbox.async-task.mq.consumer-group:lightbox-async-task-consumer}")
public class AsyncTaskMqConsumer implements RocketMQListener<String> {

    private final AsyncTaskMapper asyncTaskMapper;
    private final AsyncTaskWorker asyncTaskWorker;
    private final AsyncTaskMqProperties properties;

    public AsyncTaskMqConsumer(AsyncTaskMapper asyncTaskMapper,
                               AsyncTaskWorker asyncTaskWorker,
                               AsyncTaskMqProperties properties) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.asyncTaskWorker = asyncTaskWorker;
        this.properties = properties;
    }

    @Override
    public void onMessage(String taskIdRaw) {
        if (!properties.isEnabled()) {
            return;
        }
        Long taskId;
        try {
            taskId = Long.valueOf(taskIdRaw.trim());
        } catch (NumberFormatException ex) {
            log.error("MQ message with non-numeric task id payload: {}", taskIdRaw);
            return;
        }
        AsyncTaskEntity task = asyncTaskMapper.selectById(taskId);
        if (task == null) {
            // Row vanished (purged) — nothing to do; ack the message.
            log.debug("MQ notification for missing task id={} ignored", taskId);
            return;
        }
        boolean processed = asyncTaskWorker.processTask(task, LocalDateTime.now());
        if (!processed) {
            log.debug("MQ notification for task id={} lost the lease (already handled)", taskId);
        }
    }
}
