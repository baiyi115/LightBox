package com.natsu.lightbox.service.demo;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DemoSessionCleanupScheduler {

    private final DemoSessionLifecycleService lifecycleService;
    private final DemoWorkspacePoolService poolService;

    public DemoSessionCleanupScheduler(
            DemoSessionLifecycleService lifecycleService, DemoWorkspacePoolService poolService) {
        this.lifecycleService = lifecycleService;
        this.poolService = poolService;
    }

    @Scheduled(fixedDelayString = "${lightbox.demo.cleanup-interval-ms:60000}")
    public void cleanupExpiredSessions() {
        lifecycleService.cleanupExpired();
    }

    /** Refills the warm pool and drops workspaces built from an old release. */
    @Scheduled(
            initialDelayString = "${lightbox.demo.pool.initial-delay-ms:30000}",
            fixedDelayString = "${lightbox.demo.pool.check-interval-ms:60000}")
    public void maintainPool() {
        poolService.cleanupStale();
        poolService.ensureWarmAsync();
    }
}
