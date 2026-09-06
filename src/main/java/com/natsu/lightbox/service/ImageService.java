package com.natsu.lightbox.service;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.storage.MinioProperties;
import com.natsu.lightbox.service.storage.StoredImage;
import com.natsu.lightbox.vo.ImageUploadResponse;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.ListObjectsArgs;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.messages.DeleteError;
import io.minio.messages.DeleteObject;
import io.minio.messages.Item;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@Service
public class ImageService {

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
        "image/jpeg", "image/png", "image/gif", "image/webp"
    );
    private static final Map<String, Set<String>> ALLOWED_EXTENSIONS_BY_CONTENT_TYPE = Map.of(
        "image/jpeg", Set.of(".jpg", ".jpeg"),
        "image/png", Set.of(".png"),
        "image/gif", Set.of(".gif"),
        "image/webp", Set.of(".webp")
    );
    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;
    private final AtomicBoolean bucketReady = new AtomicBoolean();

    public ImageService(MinioClient minioClient, MinioProperties minioProperties) {
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
    }

    public ImageUploadResponse uploadNoteImage(MultipartFile file) {
        String contentType = normalizeContentType(file);
        validateFile(file, contentType);
        Long userId = SecurityUtils.getCurrentUserId();
        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = resolveExtension(originalFilename, contentType);
        String objectKey = minioProperties.imagePrefix() + "/" + userId + "/"
            + LocalDate.now().format(DATE_FORMATTER) + "/" + UUID.randomUUID() + extension;

        ensureBucketExists();
        try (InputStream inputStream = file.getInputStream()) {
            minioClient.putObject(PutObjectArgs.builder()
                .bucket(minioProperties.bucket())
                .object(objectKey)
                .stream(inputStream, file.getSize(), -1)
                .contentType(contentType)
                .build());
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to upload image");
        }

        String url = buildFileUrl(objectKey);
        return ImageUploadResponse.builder()
            .objectKey(objectKey)
            .fileName(originalFilename)
            .contentType(contentType)
            .size(file.getSize())
            .url(url)
            .markdown("![" + originalFilename + "](" + url + ")")
            .build();
    }

    public StoredImage openPublicImage(String objectKey) {
        String normalizedKey = normalizePublicObjectKey(objectKey);
        try {
            StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder()
                .bucket(minioProperties.bucket())
                .object(normalizedKey)
                .build());
            String contentType = stat.contentType();
            if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
                throw new BusinessException(ResultCode.NOT_FOUND, "Image not found");
            }
            GetObjectResponse stream = minioClient.getObject(GetObjectArgs.builder()
                .bucket(minioProperties.bucket())
                .object(normalizedKey)
                .build());
            return new StoredImage(stream, contentType, stat.size());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Image not found");
        }
    }

    public void deleteUserImages(Long userId) {
        if (userId == null) {
            return;
        }
        deleteByPrefix(minioProperties.imagePrefix() + "/" + userId + "/");
    }

    public List<String> listByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        try {
            Iterable<Result<Item>> objects = minioClient.listObjects(ListObjectsArgs.builder()
                .bucket(minioProperties.bucket())
                .prefix(normalizePrefix(prefix))
                .recursive(true)
                .build());
            for (Result<Item> result : objects) {
                Item item = result.get();
                if (item != null && !item.isDir() && StringUtils.hasText(item.objectName())) {
                    keys.add(item.objectName());
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to list objects by prefix={}", prefix, ex);
        }
        return keys;
    }

    public void deleteByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return;
        }
        try {
            List<DeleteObject> batch = new ArrayList<>(1000);
            for (String objectKey : listByPrefix(prefix)) {
                batch.add(new DeleteObject(objectKey));
                if (batch.size() == 1000) {
                    removeObjects(batch);
                }
            }
            removeObjects(batch);
        } catch (Exception ex) {
            log.warn("Failed to delete objects by prefix={}", prefix, ex);
        }
    }

    public Map<String, String> copyByPrefix(String sourcePrefix, String targetPrefix) {
        if (!StringUtils.hasText(sourcePrefix) || !StringUtils.hasText(targetPrefix)) {
            return Map.of();
        }
        String from = normalizePrefix(sourcePrefix);
        String to = normalizePrefix(targetPrefix);
        Map<String, String> copied = new java.util.LinkedHashMap<>();
        try {
            for (String sourceKey : listByPrefix(from)) {
                if (!sourceKey.startsWith(from)) {
                    continue;
                }
                String targetKey = to + sourceKey.substring(from.length());
                try (GetObjectResponse stream = minioClient.getObject(GetObjectArgs.builder()
                    .bucket(minioProperties.bucket())
                    .object(sourceKey)
                    .build())) {
                    StatObjectResponse stat = minioClient.statObject(StatObjectArgs.builder()
                        .bucket(minioProperties.bucket())
                        .object(sourceKey)
                        .build());
                    minioClient.putObject(PutObjectArgs.builder()
                        .bucket(minioProperties.bucket())
                        .object(targetKey)
                        .stream(stream, stat.size(), -1)
                        .contentType(stat.contentType())
                        .build());
                    copied.put(sourceKey, targetKey);
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to copy objects from {} to {}", from, to, ex);
        }
        return Map.copyOf(copied);
    }

    public String publicUrlForObject(String objectKey) {
        return buildFileUrl(objectKey);
    }

    public String imagePrefix() {
        return minioProperties.imagePrefix();
    }

    private String normalizePrefix(String prefix) {
        String normalized = prefix.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (!normalized.endsWith("/")) {
            normalized = normalized + "/";
        }
        return normalized;
    }

    private void removeObjects(List<DeleteObject> objects) throws Exception {
        if (objects.isEmpty()) {
            return;
        }
        Iterable<Result<DeleteError>> results = minioClient.removeObjects(RemoveObjectsArgs.builder()
            .bucket(minioProperties.bucket())
            .objects(List.copyOf(objects))
            .build());
        for (Result<DeleteError> result : results) {
            result.get();
        }
        objects.clear();
    }

    /**
     * Deletes explicit object keys (best effort) — used for orphan-image GC after
     * a note is permanently purged. Never throws: storage cleanup must not fail
     * the surrounding business flow.
     */
    public void deleteObjects(java.util.Collection<String> objectKeys) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return;
        }
        try {
            List<DeleteObject> batch = new ArrayList<>(objectKeys.size());
            for (String key : objectKeys) {
                if (StringUtils.hasText(key)) {
                    batch.add(new DeleteObject(key));
                }
            }
            removeObjects(batch);
        } catch (Exception ex) {
            log.warn("Failed to delete {} orphan image objects", objectKeys.size(), ex);
        }
    }

    /**
     * Extracts note-image object keys embedded in markdown (upload URLs point at
     * the public file endpoint and always carry the {@code note-images/} prefix).
     */
    public java.util.LinkedHashSet<String> extractImageObjectKeys(String markdown) {
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        if (!StringUtils.hasText(markdown)) {
            return keys;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
            .compile(imagePrefix() + "/[A-Za-z0-9._/\\-]+")
            .matcher(markdown);
        while (matcher.find()) {
            keys.add(matcher.group());
        }
        return keys;
    }

    private void validateFile(MultipartFile file, String contentType) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image file cannot be empty");
        }
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Only jpg, png, gif and webp images are supported");
        }
        if (file.getSize() > minioProperties.maxFileSize()) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                "Image size cannot exceed " + (minioProperties.maxFileSize() / 1024 / 1024) + "MB");
        }
        String extension = resolveExtension(sanitizeFilename(file.getOriginalFilename()), contentType);
        if (!ALLOWED_EXTENSIONS_BY_CONTENT_TYPE.getOrDefault(contentType, Set.of()).contains(extension)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image extension does not match content type");
        }
        if (!matchesImageSignature(file, contentType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image file content is invalid");
        }
    }

    private void ensureBucketExists() {
        if (bucketReady.get()) {
            return;
        }
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder()
                .bucket(minioProperties.bucket())
                .build());
            if (!exists) {
                minioClient.makeBucket(MakeBucketArgs.builder()
                    .bucket(minioProperties.bucket())
                    .build());
            }
            bucketReady.set(true);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Image storage is unavailable");
        }
    }

    private String resolveExtension(String originalFilename, String contentType) {
        String filename = StringUtils.hasText(originalFilename) ? originalFilename : "image";
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex >= 0 && dotIndex < filename.length() - 1) {
            return filename.substring(dotIndex).toLowerCase(Locale.ROOT);
        }
        return switch (contentType) {
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            default -> "";
        };
    }

    private String sanitizeFilename(String originalFilename) {
        String filename = StringUtils.hasText(originalFilename) ? StringUtils.cleanPath(originalFilename) : "image";
        int slashIndex = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        if (slashIndex >= 0 && slashIndex < filename.length() - 1) {
            filename = filename.substring(slashIndex + 1);
        }
        filename = filename.replaceAll("[\\r\\n\\[\\]()<>]", "_")
            .replaceAll("[^A-Za-z0-9._-]", "_");
        return StringUtils.hasText(filename) ? filename : "image";
    }

    private String normalizeContentType(MultipartFile file) {
        if (file == null || !StringUtils.hasText(file.getContentType())) {
            return "";
        }
        return file.getContentType().toLowerCase(Locale.ROOT);
    }

    private boolean matchesImageSignature(MultipartFile file, String contentType) {
        byte[] header = new byte[12];
        int read;
        try (InputStream inputStream = file.getInputStream()) {
            read = inputStream.read(header);
        } catch (IOException ex) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Failed to read image file");
        }
        if (read < 0) {
            read = 0;
        }
        byte[] actual = Arrays.copyOf(header, read);
        return switch (contentType) {
            case "image/jpeg" -> hasPrefix(actual, new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
            case "image/png" -> hasPrefix(actual, new byte[] {
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
            });
            case "image/gif" -> hasAsciiPrefix(actual, "GIF87a") || hasAsciiPrefix(actual, "GIF89a");
            case "image/webp" -> actual.length >= 12
                && hasAsciiPrefix(actual, "RIFF")
                && actual[8] == 'W' && actual[9] == 'E' && actual[10] == 'B' && actual[11] == 'P';
            default -> false;
        };
    }

    private boolean hasPrefix(byte[] actual, byte[] expectedPrefix) {
        if (actual.length < expectedPrefix.length) {
            return false;
        }
        for (int i = 0; i < expectedPrefix.length; i++) {
            if (actual[i] != expectedPrefix[i]) {
                return false;
            }
        }
        return true;
    }

    private boolean hasAsciiPrefix(byte[] actual, String expectedPrefix) {
        return hasPrefix(actual, expectedPrefix.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private String buildFileUrl(String objectKey) {
        String baseUrl = trimTrailingSlash(minioProperties.publicUrl());
        return baseUrl + "/" + objectKey;
    }

    private String normalizePublicObjectKey(String objectKey) {
        String normalized = objectKey == null ? "" : objectKey.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        String requiredPrefix = minioProperties.imagePrefix() + "/";
        if (!StringUtils.hasText(normalized)
            || !normalized.startsWith(requiredPrefix)
            || normalized.contains("../")
            || normalized.endsWith("/..")) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Invalid image path");
        }
        return normalized;
    }

    private String trimTrailingSlash(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
