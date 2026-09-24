package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminAiConfigUpdateRequest {

    @Size(max = 255, message = "Base URL长度不能超过255个字符")
    private String baseUrl;

    @Size(max = 255, message = "API Key长度不能超过255个字符")
    private String apiKey;

    @Size(max = 64, message = "模型名称长度不能超过64个字符")
    private String model;

    @Size(max = 64, message = "Embedding模型名称长度不能超过64个字符")
    private String embeddingModel;

    @Size(max = 255, message = "Embedding Base URL长度不能超过255个字符")
    private String embeddingBaseUrl;

    @Size(max = 255, message = "Embedding API Key长度不能超过255个字符")
    private String embeddingApiKey;

    private Boolean vectorSearchEnabled;

    private Boolean enabled;

    @Min(value = 0, message = "每日免费额度不能小于0")
    @Max(value = 100000, message = "每日免费额度过大")
    private Integer dailyFreeQuota;
}
