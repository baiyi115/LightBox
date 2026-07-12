package com.natsu.lightbox.vo;

public record DemoQuotaResponse(
    int sessionLimit,
    int sessionUsed,
    int sessionRemaining,
    int dailyLimit,
    int dailyUsed,
    int dailyRemaining
) {
}
