package com.natsu.lightbox.vo;

import java.time.LocalDateTime;

public record DemoSessionStatusResponse(
    String sessionId,
    String status,
    LocalDateTime lastSeenAt,
    LocalDateTime expiresAt
) {
}
