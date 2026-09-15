package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AdminAiConfigTestRequest {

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

    private String testType;
}
