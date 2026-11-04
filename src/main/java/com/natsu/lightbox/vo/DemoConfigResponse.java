package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record DemoConfigResponse(
        boolean enabled,
        boolean available,
        Long templateUserId,
        Long publishedReleaseId,
        String title,
        String notice,
        String defaultNoteKey,
        List<String> suggestedPrompts,
        Map<String, Boolean> capabilities,
        int sessionTtlMinutes,
        int maxActiveSessions,
        int sessionAiQuota,
        int dailyAiQuota,
        LocalDateTime updatedAt) {}
