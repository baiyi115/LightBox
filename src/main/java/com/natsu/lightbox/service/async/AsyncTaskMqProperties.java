package com.natsu.lightbox.service.async;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * MQ bridge configuration. Disabled by default: the polling Worker remains
 * the production path until the MQ link is proven equivalent, per the
 * "Worker as fallback / MQ as acceleration" design in docs/mq-design.md.
 */
@Data
@Component
@ConfigurationProperties(prefix = "lightbox.async-task.mq")
public class AsyncTaskMqProperties {

    /** Master switch for the MQ bridge (producer + consumer). */
    private boolean enabled = false;

    /** Topic carrying outbox task notifications. */
    private String topic = "lightbox-async-task";

    /** Consumer group; one group = one logical consumer of the topic. */
    private String consumerGroup = "lightbox-async-task-consumer";

    /**
     * If true, the polling Worker is disabled once MQ is enabled — for A/B
     * runs. Default false keeps the Worker as the fallback/relay path.
     */
    private boolean disableWorkerWhenEnabled = false;
}
