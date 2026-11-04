package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.AfterCommitExecutor;
import java.time.Duration;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.stereotype.Component;

/**
 * Publishes a notification after an outbox row is committed.
 *
 * The message is a *notification*, not the task itself: it carries only the
 * task id. If the send fails or the message is lost, the polling Worker (or a
 * broker-side retry) still finds the row via the database, so delivery is
 * best-effort on top of an at-least-once-by-polling floor. The consumer's
 * lease acquisition makes re-consumption harmless.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "lightbox.async-task.mq.enabled", havingValue = "true")
public class AsyncTaskMqProducer {

    public static final String TASK_ID_HEADER = "taskId";
    private static final long SEND_TIMEOUT_MILLIS = 3000;
    /** Broker default messageDelayLevel table, in seconds; level n is DELAY_LEVEL_SECONDS[n - 1]. */
    private static final long[] DELAY_LEVEL_SECONDS = {
        1, 5, 10, 30, 60, 120, 180, 240, 300, 360, 420, 480, 540, 600, 1200, 1800, 3600, 7200
    };

    private final RocketMQTemplate rocketMQTemplate;
    private final AsyncTaskMqProperties properties;
    private final AfterCommitExecutor afterCommitExecutor;

    public AsyncTaskMqProducer(
            RocketMQTemplate rocketMQTemplate,
            AsyncTaskMqProperties properties,
            AfterCommitExecutor afterCommitExecutor) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.properties = properties;
        this.afterCommitExecutor = afterCommitExecutor;
    }

    /**
     * Publishes after the surrounding transaction commits. If no transaction
     * is active (e.g. re-publish from a sweep), sends immediately — the row
     * already exists, so a pre-commit send would be a phantom notification.
     */
    public void notifyTaskCommitted(Long taskId) {
        notifyTaskCommitted(taskId, Duration.ZERO);
    }

    /**
     * Delayed variant for debounced tasks: a notification that arrives before
     * next_run_at loses the lease and is dropped, so it must not fire early.
     */
    public void notifyTaskCommitted(Long taskId, Duration delay) {
        if (!properties.isEnabled() || taskId == null) {
            return;
        }
        int delayLevel = delayLevelAtLeast(delay);
        afterCommitExecutor.execute("mq-notify-task-" + taskId, () -> send(taskId, delayLevel));
    }

    /** Smallest broker delay level not shorter than the delay; 0 means deliver now. */
    static int delayLevelAtLeast(Duration delay) {
        if (delay == null || delay.isZero() || delay.isNegative()) {
            return 0;
        }
        long seconds = (delay.toMillis() + 999) / 1000;
        for (int i = 0; i < DELAY_LEVEL_SECONDS.length; i++) {
            if (DELAY_LEVEL_SECONDS[i] >= seconds) {
                return i + 1;
            }
        }
        return DELAY_LEVEL_SECONDS.length;
    }

    private void send(Long taskId, int delayLevel) {
        try {
            rocketMQTemplate.asyncSend(
                    properties.getTopic(),
                    new GenericMessage<>(String.valueOf(taskId), Map.of(TASK_ID_HEADER, taskId)),
                    new SendCallback() {
                        @Override
                        public void onSuccess(SendResult sendResult) {
                            log.debug("MQ notification sent for task id={}, msgId={}", taskId, sendResult.getMsgId());
                        }

                        @Override
                        public void onException(Throwable ex) {
                            // Notification loss is tolerated by design: the
                            // Worker's polling floor still picks the task up.
                            log.warn(
                                    "MQ notification failed for task id={} (Worker polling will cover it)", taskId, ex);
                        }
                    },
                    SEND_TIMEOUT_MILLIS,
                    delayLevel);
        } catch (Exception ex) {
            log.warn("MQ send threw for task id={} (Worker polling will cover it)", taskId, ex);
        }
    }
}
