package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.Map;

public record DemoSessionResponse(
        String sessionId,
        String accessToken,
        String tokenType,
        LocalDateTime expiresAt,
        Long defaultNoteId,
        int aiQuota,
        Map<String, Boolean> capabilities) {}
