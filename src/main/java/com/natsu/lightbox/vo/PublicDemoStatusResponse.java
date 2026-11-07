package com.natsu.lightbox.vo;

import java.util.List;
import java.util.Map;

public record PublicDemoStatusResponse(
        boolean available,
        String title,
        String notice,
        String defaultNoteKey,
        List<String> suggestedPrompts,
        Map<String, Boolean> capabilities,
        int sessionTtlMinutes,
        boolean warmingUp) {
    public static PublicDemoStatusResponse from(DemoConfigResponse config, boolean warmingUp) {
        return new PublicDemoStatusResponse(
                config.available(),
                config.title(),
                config.notice(),
                config.defaultNoteKey(),
                config.suggestedPrompts(),
                config.capabilities(),
                config.sessionTtlMinutes(),
                warmingUp);
    }
}
