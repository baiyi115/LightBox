package com.natsu.lightbox.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserAiQuotaResponse {
    private Integer dailyQuota;
    private Integer usedCount;
    private Integer remainingQuota;
    private Boolean unlimited;
}
