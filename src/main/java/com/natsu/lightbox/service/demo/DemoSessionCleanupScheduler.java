package com.natsu.lightbox.service.demo;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class DemoSessionCleanupScheduler {

    private final DemoSessionLifecycleService lifecycleService;

    public DemoSessionCleanupScheduler(DemoSessionLifecycleService lifecycleService) {
        this.lifecycleService = lifecycleService;
    }

    @Scheduled(fixedDelayString = "${lightbox.demo.cleanup-interval-ms:60000}")
    public void cleanupExpiredSessions() {
        lifecycleService.cleanupExpired();
    }
}
