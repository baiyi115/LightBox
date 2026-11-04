package com.natsu.lightbox.service.maintenance;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * How long housekeeping tables keep their rows. All of them grow with usage and
 * none is needed for the product to work, so they get a bounded lifetime.
 */
@Data
@Component
@ConfigurationProperties(prefix = "lightbox.retention")
public class RetentionProperties {

    /** Cleanly finished outbox rows (succeeded, skipped). */
    private int asyncTaskDays = 7;

    /** Dead outbox rows, kept longer because they are the ones worth inspecting. */
    private int asyncTaskFailureDays = 30;

    /** Audit trail written by {@code @OperationLog}. */
    private int operationLogDays = 90;
}
