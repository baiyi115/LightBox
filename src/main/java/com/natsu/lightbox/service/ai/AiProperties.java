package com.natsu.lightbox.service.ai;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "lightbox.ai")
public class AiProperties {

    private boolean enabled;
    private boolean autoApplyTagsEnabled;
    private Duration answerCacheTtl = Duration.ofMinutes(10);
    private Duration connectTimeout = Duration.ofSeconds(3);
    private Duration readTimeout = Duration.ofSeconds(15);
    private Duration taskTimeout = Duration.ofSeconds(15);
    private String baseUrl;
    private String apiKey;
    private String model;
}

