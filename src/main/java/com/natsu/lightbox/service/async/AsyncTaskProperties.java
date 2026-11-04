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
    /** Candidates read per poll; each is leased right before it runs, so a small batch keeps them fresh. */
    private int pollBatchSize = 10;
    /** Must outlast the slowest handler (rate-limit wait + model read timeout), or a second worker re-runs it. */
    private Duration leaseDuration = Duration.ofMinutes(5);

    private Duration retryBackoff = Duration.ofSeconds(2);
    private int maxAttempts = 5;
    /**
     * Quiet period after the last edit before note AI tasks run. Each autosave
     * merges into the pending row and pushes it back, so a writing session
     * costs one model call instead of one per save.
     */
    private Duration noteAiDebounce = Duration.ofSeconds(60);
}
