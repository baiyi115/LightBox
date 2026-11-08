package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * A preview workspace answers twice: the exchange returns while the clone is
 * still running (PREPARING, no token), and the poll returns the token once the
 * workspace is ACTIVE. Cloning a template takes minutes, so it never runs
 * inside an HTTP request.
 */
public record DemoPreviewSessionResponse(
        String sessionId,
        String status,
        LocalDateTime expiresAt,
        String accessToken,
        String tokenType,
        Long defaultNoteId,
        Integer aiQuota,
        Map<String, Boolean> capabilities) {

    public static final String PREPARING = "PREPARING";
    public static final String ACTIVE = "ACTIVE";

    public static DemoPreviewSessionResponse preparing(String sessionId, LocalDateTime expiresAt) {
        return new DemoPreviewSessionResponse(
                sessionId, PREPARING, expiresAt, null, null, null, null, Map.of());
    }
}
