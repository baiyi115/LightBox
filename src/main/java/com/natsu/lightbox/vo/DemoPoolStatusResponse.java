package com.natsu.lightbox.vo;

public record DemoPoolStatusResponse(
        boolean enabled,
        int targetSize,
        long readySessions,
        long preparingSessions,
        boolean warmingUp,
        Long publishedReleaseId) {}
