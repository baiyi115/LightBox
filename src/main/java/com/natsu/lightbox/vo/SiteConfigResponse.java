package com.natsu.lightbox.vo;

import java.time.LocalDateTime;

public record SiteConfigResponse(
    boolean registrationEnabled,
    Long updatedBy,
    LocalDateTime updatedAt
) {
}
