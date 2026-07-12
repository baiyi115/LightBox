package com.natsu.lightbox.vo;

import java.time.LocalDateTime;

public record DemoPreviewCodeResponse(
    String code,
    LocalDateTime expiresAt
) {
}
