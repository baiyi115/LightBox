package com.natsu.lightbox.service.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "lightbox.storage.minio")
public record MinioProperties(
    String endpoint,
    String publicUrl,
    String accessKey,
    String secretKey,
    String bucket,
    String imagePrefix,
    long maxFileSize
) {

    public MinioProperties {
        publicUrl = publicUrl == null || publicUrl.isBlank() ? endpoint : publicUrl;
        imagePrefix = imagePrefix == null || imagePrefix.isBlank() ? "note-images" : imagePrefix;
        maxFileSize = maxFileSize <= 0 ? 5 * 1024 * 1024 : maxFileSize;
    }
}
