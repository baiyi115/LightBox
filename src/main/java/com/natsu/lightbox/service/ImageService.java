package com.natsu.lightbox.service;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.storage.LocalStorageProperties;
import com.natsu.lightbox.service.storage.MinioProperties;
import com.natsu.lightbox.service.storage.StorageProperties;
import com.natsu.lightbox.service.storage.StoredImage;
import com.natsu.lightbox.vo.ImageUploadResponse;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectsArgs;
import io.minio.Result;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
import io.minio.messages.DeleteError;
import io.minio.messages.DeleteObject;
import io.minio.messages.Item;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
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

    private final MinioClient minioClient;
    private final MinioProperties minioProperties;
    private final LocalStorageProperties localProperties;
    private final StorageProperties storageProperties;
    private final AtomicBoolean bucketReady = new AtomicBoolean();

    public ImageService(MinioClient minioClient, MinioProperties minioProperties) {
        this(minioClient, minioProperties, null, new StorageProperties("minio"));
    }

    public ImageService(LocalStorageProperties localProperties) {
        this(null, null, localProperties, new StorageProperties("local"));
    }

    @Autowired
    public ImageService(@Autowired(required = false) MinioClient minioClient,
                        @Autowired(required = false) MinioProperties minioProperties,
                        @Autowired(required = false) LocalStorageProperties localProperties,
                        @Autowired(required = false) StorageProperties storageProperties) {
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
        this.localProperties = localProperties != null ? localProperties : new LocalStorageProperties(null, null, null, 0);
        this.storageProperties = storageProperties != null ? storageProperties : new StorageProperties(minioClient != null ? "minio" : "local");
    }

    public ImageUploadResponse uploadNoteImage(MultipartFile file) { return uploadNoteImage(file, null); }

    public String plannedArchiveKey(MultipartFile file, String generation) {
        String type = normalizeContentType(file);
        validateFile(file, type);
        try {
            String hash = calculateSha256(file.getBytes());
            return imagePrefix() + "/" + SecurityUtils.getCurrentUserId() + "/imports/" + generation + "/"
                + hash + resolveExtension(sanitizeFilename(file.getOriginalFilename()), type);
        } catch (IOException ex) { throw new IllegalStateException("Cannot read image", ex); }
    }

    public ImageUploadResponse uploadNoteImage(MultipartFile file, String generation) {
        if (generation != null && !generation.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("Invalid upload generation");
        String contentType = normalizeContentType(file);
        validateFile(file, contentType);
        Long userId = SecurityUtils.getCurrentUserId();
        if (userId == null) {
            userId = 0L;
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to read image bytes");
        }

        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = resolveExtension(originalFilename, contentType);
        String sha256Hex = calculateSha256(bytes);

        // 2-level directory sharding by SHA-256 hash prefix
        String shard1 = sha256Hex.substring(0, 2);
        String shard2 = sha256Hex.substring(2, 4);

        // User isolation: {imagePrefix}/{userId}/{shard1}/{shard2}/{sha256Hex}{extension}
        String objectKey = generation == null
            ? imagePrefix() + "/" + userId + "/" + shard1 + "/" + shard2 + "/" + sha256Hex + extension
            : plannedArchiveKey(file, generation);

        if (isLocalMode()) {
            Path targetPath = resolveLocalPath(objectKey);
            try {
                Files.createDirectories(targetPath.getParent());
                if (!Files.exists(targetPath)) {
                    Files.write(targetPath, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                }
            } catch (IOException ex) {
                log.error("Failed to store image to local storage at {}", targetPath, ex);
                throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to upload image");
            }
        } else {
            ensureBucketExists();
            try (InputStream inputStream = new ByteArrayInputStream(bytes)) {
                minioClient.putObject(PutObjectArgs.builder()
                    .bucket(minioProperties.bucket())
                    .object(objectKey)
                    .stream(inputStream, bytes.length, -1)
                    .contentType(contentType)
                    .build());
            } catch (Exception ex) {
                throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to upload image");
            }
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

        if (isLocalMode()) {
            Path targetPath = resolveLocalPath(normalizedKey);

            if (!Files.exists(targetPath) || !Files.isRegularFile(targetPath)) {
                throw new BusinessException(ResultCode.NOT_FOUND, "Image not found");
            }

            String contentType = probeContentType(targetPath);
            if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
                throw new BusinessException(ResultCode.NOT_FOUND, "Image not found");
            }

            try {
                long size = Files.size(targetPath);
                InputStream stream = Files.newInputStream(targetPath, StandardOpenOption.READ);
                return new StoredImage(stream, contentType, size);
            } catch (IOException ex) {
                throw new BusinessException(ResultCode.NOT_FOUND, "Image not found");
            }
        } else {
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
    }

    public void deleteUserImages(Long userId) {
        if (userId == null) {
            return;
        }
        deleteByPrefix(imagePrefix() + "/" + userId + "/");
    }

    public List<String> listByPrefix(String prefix) { return listByPrefix(prefix, false); }

    public List<String> listByPrefixStrict(String prefix) { return listByPrefix(prefix, true); }

    private List<String> listByPrefix(String prefix, boolean strict) {
        if (!StringUtils.hasText(prefix)) {
            return List.of();
        }
        String normalized = normalizePrefix(prefix);

        if (isLocalMode()) {
            Path root = getUploadRootDir();
            Path prefixDir = root.resolve(normalized).normalize();
            if (!prefixDir.startsWith(root) || !Files.exists(prefixDir)) {
                return List.of();
            }

            List<String> keys = new ArrayList<>();
            try (Stream<Path> stream = Files.walk(prefixDir)) {
                stream.filter(Files::isRegularFile).forEach(path -> {
                    Path relative = root.relativize(path);
                    keys.add(relative.toString().replace('\\', '/'));
                });
            } catch (IOException ex) {
                if (strict) throw new IllegalStateException("Cannot enumerate resource manifest", ex);
                log.warn("Failed to list local files by prefix={}", prefix, ex);
            }
            Collections.sort(keys);
            return keys;
        } else {
            List<String> keys = new ArrayList<>();
            try {
                Iterable<Result<Item>> objects = minioClient.listObjects(ListObjectsArgs.builder()
                    .bucket(minioProperties.bucket())
                    .prefix(normalized)
                    .recursive(true)
                    .build());
                for (Result<Item> result : objects) {
                    Item item = result.get();
                    if (item != null && !item.isDir() && StringUtils.hasText(item.objectName())) {
                        keys.add(item.objectName());
                    }
                }
            } catch (Exception ex) {
                if (strict) throw new IllegalStateException("Cannot enumerate resource manifest", ex);
                log.warn("Failed to list objects by prefix={}", prefix, ex);
            }
            return keys;
        }
    }

    public void deleteByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return;
        }
        String normalized = normalizePrefix(prefix);

        if (isLocalMode()) {
            Path root = getUploadRootDir();
            Path targetDir = root.resolve(normalized).normalize();
            if (!targetDir.startsWith(root) || !Files.exists(targetDir)) {
                return;
            }

            try (Stream<Path> stream = Files.walk(targetDir)) {
                stream.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ex) {
                        log.warn("Failed to delete local file {}", path, ex);
                    }
                });
            } catch (IOException ex) {
                log.warn("Failed to delete directory by prefix={}", prefix, ex);
            }
        } else {
            try {
                List<DeleteObject> batch = new ArrayList<>(1000);
                for (String objectKey : listByPrefix(prefix)) {
                    batch.add(new DeleteObject(objectKey));
                    if (batch.size() == 1000) {
                        removeMinioObjects(batch);
                    }
                }
                removeMinioObjects(batch);
            } catch (Exception ex) {
                log.warn("Failed to delete objects by prefix={}", prefix, ex);
            }
        }
    }

    public Map<String, String> copyByPrefix(String sourcePrefix, String targetPrefix) {
        if (!StringUtils.hasText(sourcePrefix) || !StringUtils.hasText(targetPrefix)) {
            return Map.of();
        }
        String from = normalizePrefix(sourcePrefix);
        String to = normalizePrefix(targetPrefix);
        Map<String, String> copied = new LinkedHashMap<>();

        if (isLocalMode()) {
            List<String> sourceKeys = listByPrefix(from);
            Path root = getUploadRootDir();

            for (String sourceKey : sourceKeys) {
                if (!sourceKey.startsWith(from)) {
                    continue;
                }
                String subPath = sourceKey.substring(from.length());
                String targetKey = to + subPath;

                Path srcPath = root.resolve(sourceKey).normalize();
                Path dstPath = root.resolve(targetKey).normalize();

                if (!srcPath.startsWith(root) || !dstPath.startsWith(root)) {
                    continue;
                }

                try {
                    Files.createDirectories(dstPath.getParent());
                    Files.copy(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING);
                    copied.put(sourceKey, targetKey);
                } catch (IOException ex) {
                    log.warn("Failed to copy {} to {}", srcPath, dstPath, ex);
                }
            }
        } else {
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
        }

        return Map.copyOf(copied);
    }

    /** Internal manifest operations: failures must reach the durable cleanup worker. */
    public void copyObjectStrict(String sourceKey, String targetKey) {
        String source = normalizePublicObjectKey(sourceKey);
        String target = normalizePublicObjectKey(targetKey);
        try {
            if (isLocalMode()) {
                Path destination = resolveLocalPath(target);
                Files.createDirectories(destination.getParent());
                Files.copy(resolveLocalPath(source), destination, StandardCopyOption.REPLACE_EXISTING);
            } else {
                StoredImage sourceImage = openPublicImage(source);
                try (InputStream input = sourceImage.inputStream()) {
                    minioClient.putObject(PutObjectArgs.builder().bucket(minioProperties.bucket()).object(target)
                        .stream(input, sourceImage.contentLength(), -1).contentType(sourceImage.contentType()).build());
                }
            }
        } catch (Exception ex) { throw new IllegalStateException("Image copy failed", ex); }
    }

    public void deleteObjectStrict(String objectKey) {
        String key = normalizePublicObjectKey(objectKey);
        try {
            if (isLocalMode()) Files.deleteIfExists(resolveLocalPath(key));
            else minioClient.removeObject(io.minio.RemoveObjectArgs.builder().bucket(minioProperties.bucket()).object(key).build());
        } catch (Exception ex) { throw new IllegalStateException("Image deletion failed", ex); }
    }

    public java.util.List<String> ownedDeletableKeys(Long ownerId, Collection<String> keys) {
        if (ownerId == null || keys == null) return java.util.List.of();
        String prefix = imagePrefix() + "/" + ownerId + "/";
        return keys.stream().filter(key -> key != null && key.startsWith(prefix) && !key.contains("/releases/")
            && !key.contains("..") && !key.contains("\\")).distinct().toList();
    }

    public void deleteOwnedObjects(Long ownerId, Collection<String> objectKeys) {
        if (ownerId == null || objectKeys == null) return;
        String prefix = imagePrefix() + "/" + ownerId + "/";
        deleteObjects(objectKeys.stream().filter(key -> key != null && key.startsWith(prefix) && !key.contains("/releases/")
            && !key.contains("..") && !key.contains("\\")).toList());
    }

    public void deleteObjects(Collection<String> objectKeys) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return;
        }

        if (isLocalMode()) {
            Path root = getUploadRootDir();
            for (String key : objectKeys) {
                if (!StringUtils.hasText(key)) {
                    continue;
                }
                try {
                    Path targetPath = root.resolve(normalizePrefix(key).replaceAll("/$", "")).normalize();
                    if (targetPath.startsWith(root) && Files.isRegularFile(targetPath)) {
                        Files.deleteIfExists(targetPath);
                    }
                } catch (Exception ex) {
                    log.warn("Failed to delete local object key {}", key, ex);
                }
            }
        } else {
            try {
                List<DeleteObject> batch = new ArrayList<>(objectKeys.size());
                for (String key : objectKeys) {
                    if (StringUtils.hasText(key)) {
                        batch.add(new DeleteObject(key));
                    }
                }
                removeMinioObjects(batch);
            } catch (Exception ex) {
                log.warn("Failed to delete {} orphan image objects", objectKeys.size(), ex);
            }
        }
    }

    public LinkedHashSet<String> extractImageObjectKeys(String markdown) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (!StringUtils.hasText(markdown)) {
            return keys;
        }
        Matcher matcher = Pattern
            .compile(Pattern.quote(imagePrefix()) + "/[A-Za-z0-9._/\\-]+")
            .matcher(markdown);
        while (matcher.find()) {
            keys.add(matcher.group());
        }
        return keys;
    }

    public String publicUrlForObject(String objectKey) {
        return buildFileUrl(objectKey);
    }

    public String imagePrefix() {
        if (isLocalMode()) {
            return localProperties.imagePrefix();
        }
        return minioProperties != null ? minioProperties.imagePrefix() : "note-images";
    }

    public boolean isLocalMode() {
        return storageProperties == null || storageProperties.isLocal() || minioClient == null;
    }

    private Path getUploadRootDir() {
        Path root = Paths.get(localProperties.uploadDir()).toAbsolutePath().normalize();
        try {
            if (!Files.exists(root)) {
                Files.createDirectories(root);
            }
        } catch (IOException ex) {
            log.error("Failed to initialize upload root directory {}", root, ex);
        }
        return root;
    }

    private Path resolveLocalPath(String objectKey) {
        Path root = getUploadRootDir();
        String sanitizedKey = objectKey.replace('\\', '/');
        while (sanitizedKey.startsWith("/")) {
            sanitizedKey = sanitizedKey.substring(1);
        }
        Path resolved = root.resolve(sanitizedKey).normalize();
        if (!resolved.startsWith(root)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Invalid image path traversal");
        }
        return resolved;
    }

    private String calculateSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(data);
            StringBuilder hexString = new StringBuilder(2 * hash.length);
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) {
                    hexString.append('0');
                }
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private void validateFile(MultipartFile file, String contentType) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image file cannot be empty");
        }
        if (!ALLOWED_CONTENT_TYPES.contains(contentType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Only jpg, png, gif and webp images are supported");
        }
        long maxFileSize = isLocalMode() ? localProperties.maxFileSize() : (minioProperties != null ? minioProperties.maxFileSize() : 5 * 1024 * 1024);
        if (file.getSize() > maxFileSize) {
            throw new BusinessException(ResultCode.BAD_REQUEST,
                "Image size cannot exceed " + (maxFileSize / 1024 / 1024) + "MB");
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

    private void removeMinioObjects(List<DeleteObject> objects) throws Exception {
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
        String baseUrl = isLocalMode()
            ? trimTrailingSlash(localProperties.publicUrl())
            : (minioProperties != null ? trimTrailingSlash(minioProperties.publicUrl()) : "/api/public/files");
        return baseUrl + "/" + objectKey;
    }

    private String normalizePublicObjectKey(String objectKey) {
        String normalized = objectKey == null ? "" : objectKey.replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        String requiredPrefix = imagePrefix() + "/";
        if (!StringUtils.hasText(normalized)
            || !normalized.startsWith(requiredPrefix)
            || normalized.contains("../")
            || normalized.endsWith("/..")) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Invalid image path");
        }
        return normalized;
    }

    private String probeContentType(Path path) {
        try {
            String probed = Files.probeContentType(path);
            if (StringUtils.hasText(probed)) {
                return probed.toLowerCase(Locale.ROOT);
            }
        } catch (IOException ignored) {
        }
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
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

    private String trimTrailingSlash(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
