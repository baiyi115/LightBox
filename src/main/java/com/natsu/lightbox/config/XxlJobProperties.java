package com.natsu.lightbox.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "lightbox.xxl-job")
public class XxlJobProperties {

    private boolean enabled = false;
    private String adminAddresses = "http://127.0.0.1:8088/xxl-job-admin";
    private String accessToken;
    private String executorAppname = "lightbox-executor";
    private String executorAddress;
    private String executorIp;
    private int executorPort = 9999;
    private String logPath = "./logs/xxl-job";
    private int logRetentionDays = 30;
}
