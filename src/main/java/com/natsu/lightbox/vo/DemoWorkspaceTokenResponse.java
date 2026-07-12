package com.natsu.lightbox.vo;

import java.time.LocalDateTime;

public record DemoWorkspaceTokenResponse(
    String accessToken,
    String tokenType,
    Long userId,
    LocalDateTime expiresAt
) {
}
