package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

public record DemoConfigUpdateRequest(
        @NotNull Boolean enabled,
        @NotBlank @Size(max = 120) String title,
        @NotBlank @Size(max = 255) String notice,
        @Size(max = 64) String defaultNoteKey,
        @NotNull @Size(max = 10) List<@NotBlank @Size(max = 120) String> suggestedPrompts,
        @NotNull Map<String, Boolean> capabilities,
        @NotNull @Min(10) @Max(1440) Integer sessionTtlMinutes,
        @NotNull @Min(1) @Max(1000) Integer maxActiveSessions,
        @NotNull @Min(0) @Max(10000) Integer sessionAiQuota,
        @NotNull @Min(0) @Max(1000000) Integer dailyAiQuota) {}
