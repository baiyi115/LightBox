package com.natsu.lightbox.service.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "lightbox.storage.local")
public record LocalStorageProperties(
    String uploadDir,
    String publicUrl,
    String imagePrefix,
    long maxFileSize
) {
    public LocalStorageProperties {
        uploadDir = uploadDir == null || uploadDir.isBlank() ? "./uploads" : uploadDir;
        publicUrl = publicUrl == null || publicUrl.isBlank() ? "/api/public/files" : publicUrl;
        imagePrefix = imagePrefix == null || imagePrefix.isBlank() ? "note-images" : imagePrefix;
        maxFileSize = maxFileSize <= 0 ? 5 * 1024 * 1024 : maxFileSize;
    }
}
