package com.natsu.lightbox.service.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "lightbox.storage")
public record StorageProperties(
    String type
) {
    public StorageProperties {
        type = (type == null || type.isBlank()) ? "local" : type.trim().toLowerCase();
    }

    public boolean isLocal() {
        return "local".equals(type);
    }

    public boolean isMinio() {
        return "minio".equals(type);
    }
}
