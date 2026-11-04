package com.natsu.lightbox.service.storage;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "lightbox.storage.minio")
public record MinioProperties(
        @NotBlank(message = "MinIO endpoint cannot be blank") String endpoint,
        String publicUrl,
        @NotBlank(message = "MinIO access key cannot be blank") String accessKey,
        @NotBlank(message = "MinIO secret key cannot be blank") String secretKey,
        @NotBlank(message = "MinIO bucket cannot be blank") String bucket,
        String imagePrefix,
        long maxFileSize) {

    public MinioProperties {
        publicUrl = publicUrl == null || publicUrl.isBlank() ? endpoint : publicUrl;
        imagePrefix = imagePrefix == null || imagePrefix.isBlank() ? "note-images" : imagePrefix;
        maxFileSize = maxFileSize <= 0 ? 5 * 1024 * 1024 : maxFileSize;
    }
}
