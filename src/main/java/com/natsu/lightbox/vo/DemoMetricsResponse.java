package com.natsu.lightbox.vo;

public record DemoMetricsResponse(
        boolean enabled,
        Long publishedReleaseId,
        long activeSessions,
        long publicSessions,
        long previewSessions,
        int maxActiveSessions,
        int dailyAiQuota,
        long dailyAiUsed) {}
