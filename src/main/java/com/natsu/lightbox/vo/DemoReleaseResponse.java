package com.natsu.lightbox.vo;

import java.time.LocalDateTime;

public record DemoReleaseResponse(
        Long id,
        int version,
        int snapshotSchemaVersion,
        String checksum,
        String status,
        Long createdBy,
        LocalDateTime createdAt,
        LocalDateTime publishedAt) {}
