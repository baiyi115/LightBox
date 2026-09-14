package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.AfterCommitExecutor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.support.GenericMessage;
import org.springframework.stereotype.Component;

import java.util.Map;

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

    private final RocketMQTemplate rocketMQTemplate;
    private final AsyncTaskMqProperties properties;
    private final AfterCommitExecutor afterCommitExecutor;

    public AsyncTaskMqProducer(RocketMQTemplate rocketMQTemplate,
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
        if (!properties.isEnabled() || taskId == null) {
            return;
        }
        afterCommitExecutor.execute("mq-notify-task-" + taskId, () -> send(taskId));
    }

    private void send(Long taskId) {
        try {
            rocketMQTemplate.asyncSend(properties.getTopic(),
                new GenericMessage<>(String.valueOf(taskId), Map.of(TASK_ID_HEADER, taskId)),
                new SendCallback() {
                    @Override
                    public void onSuccess(SendResult sendResult) {
                        log.debug("MQ notification sent for task id={}, msgId={}",
                            taskId, sendResult.getMsgId());
                    }

                    @Override
                    public void onException(Throwable ex) {
                        // Notification loss is tolerated by design: the
                        // Worker's polling floor still picks the task up.
                        log.warn("MQ notification failed for task id={} (Worker polling will cover it)",
                            taskId, ex);
                    }
                });
        } catch (Exception ex) {
            log.warn("MQ send threw for task id={} (Worker polling will cover it)", taskId, ex);
        }
    }
}
