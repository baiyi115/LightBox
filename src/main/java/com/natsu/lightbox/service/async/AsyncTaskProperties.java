package com.natsu.lightbox.service.async;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lightbox.async-task")
public class AsyncTaskProperties {
    private boolean enabled = true;
    private int pollBatchSize = 50;
    private Duration pollInterval = Duration.ofMillis(500);
    private Duration leaseDuration = Duration.ofSeconds(30);
    private Duration retryBackoff = Duration.ofSeconds(2);
    private int maxAttempts = 5;
}
