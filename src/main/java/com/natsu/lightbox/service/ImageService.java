package com.natsu.lightbox.service;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.storage.ObjectStorage;
import com.natsu.lightbox.service.storage.StoredImage;
import com.natsu.lightbox.vo.ImageUploadResponse;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * Image validation, key naming and the object-key helpers the rest of the
 * application uses. The bytes themselves go through {@link ObjectStorage}.
 */
@Slf4j
@Service
public class ImageService {

    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("image/jpeg", "image/png", "image/gif", "image/webp");
    private static final Map<String, Set<String>> ALLOWED_EXTENSIONS_BY_CONTENT_TYPE = Map.of(
            "image/jpeg", Set.of(".jpg", ".jpeg"),
            "image/png", Set.of(".png"),
            "image/gif", Set.of(".gif"),
            "image/webp", Set.of(".webp"));

    private final ObjectStorage storage;

    public ImageService(ObjectStorage storage) {
        this.storage = storage;
    }

    public ImageUploadResponse uploadNoteImage(MultipartFile file) {
        return uploadNoteImage(file, null);
    }

    /** Key an image would get when imported into a workspace archive, without uploading it. */
    public String plannedArchiveKey(MultipartFile file, String generation) {
        String contentType = normalizeContentType(file);
        validateFile(file, contentType);
        byte[] bytes = readBytes(file);
        String hash = calculateSha256(bytes);
        String extension = resolveExtension(sanitizeFilename(file.getOriginalFilename()), contentType);
        return archiveKey(SecurityUtils.getCurrentUserId(), generation, hash, extension);
    }

    public ImageUploadResponse uploadNoteImage(MultipartFile file, String generation) {
        if (generation != null && !generation.matches("[a-f0-9-]{36}")) {
            throw new IllegalArgumentException("Invalid upload generation");
        }
        String contentType = normalizeContentType(file);
        validateFile(file, contentType);
        byte[] bytes = readBytes(file);

        String originalFilename = sanitizeFilename(file.getOriginalFilename());
        String extension = resolveExtension(originalFilename, contentType);
        String sha256Hex = calculateSha256(bytes);

        String objectKey = generation == null
                ? noteImageKey(SecurityUtils.getCurrentUserId(), sha256Hex, extension)
                : archiveKey(SecurityUtils.getCurrentUserId(), generation, sha256Hex, extension);
        storage.put(objectKey, bytes, contentType);

        String url = storage.publicUrl(objectKey);
        return ImageUploadResponse.builder()
                .objectKey(objectKey)
                .fileName(originalFilename)
                .contentType(contentType)
                .size(file.getSize())
                .url(url)
                .markdown("![" + originalFilename + "](" + url + ")")
                .build();
    }

    /** User isolation plus two levels of hash sharding: note-images/{user}/{hh}/{hh}/{sha256}{ext}. */
    private String noteImageKey(Long userId, String sha256Hex, String extension) {
        return imagePrefix() + "/" + requireUserId(userId) + "/" + sha256Hex.substring(0, 2) + "/"
                + sha256Hex.substring(2, 4) + "/" + sha256Hex + extension;
    }

    private String archiveKey(Long userId, String generation, String sha256Hex, String extension) {
        return imagePrefix() + "/" + requireUserId(userId) + "/imports/" + generation + "/" + sha256Hex + extension;
    }

    private static Long requireUserId(Long userId) {
        return userId == null ? 0L : userId;
    }

    public StoredImage openPublicImage(String objectKey) {
        return storage.open(normalizePublicObjectKey(objectKey));
    }

    public void deleteUserImages(Long userId) {
        if (userId == null) {
            return;
        }
        storage.deleteByPrefix(imagePrefix() + "/" + userId + "/");
    }

    public List<String> listByPrefix(String prefix) {
        return storage.list(prefix);
    }

    public List<String> listByPrefixStrict(String prefix) {
        return storage.listStrict(prefix);
    }

    public void deleteByPrefix(String prefix) {
        storage.deleteByPrefix(prefix);
    }

    public Map<String, String> copyByPrefix(String sourcePrefix, String targetPrefix) {
        return storage.copyByPrefix(sourcePrefix, targetPrefix);
    }

    /** Internal manifest operations: failures must reach the durable cleanup worker. */
    public void copyObjectStrict(String sourceKey, String targetKey) {
        storage.copyStrict(normalizePublicObjectKey(sourceKey), normalizePublicObjectKey(targetKey));
    }

    public void deleteObjectStrict(String objectKey) {
        storage.deleteStrict(normalizePublicObjectKey(objectKey));
    }

    public List<String> ownedDeletableKeys(Long ownerId, Collection<String> keys) {
        if (ownerId == null || keys == null) return List.of();
        String prefix = imagePrefix() + "/" + ownerId + "/";
        return keys.stream()
                .filter(key -> isOwnedDeletableKey(key, prefix))
                .distinct()
                .toList();
    }

    public void deleteOwnedObjects(Long ownerId, Collection<String> objectKeys) {
        if (ownerId == null || objectKeys == null) return;
        String prefix = imagePrefix() + "/" + ownerId + "/";
        List<String> deletable = objectKeys.stream()
                .filter(key -> isOwnedDeletableKey(key, prefix))
                .toList();
        if (!deletable.isEmpty()) {
            storage.deleteAll(deletable);
        }
    }

    private static boolean isOwnedDeletableKey(String key, String ownerPrefix) {
        return key != null
                && key.startsWith(ownerPrefix)
                && !key.contains("/releases/")
                && !key.contains("..")
                && !key.contains("\\");
    }

    public LinkedHashSet<String> extractImageObjectKeys(String markdown) {
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        if (!StringUtils.hasText(markdown)) {
            return keys;
        }
        Matcher matcher = Pattern.compile(Pattern.quote(imagePrefix()) + "/[A-Za-z0-9._/\\-]+")
                .matcher(markdown);
        while (matcher.find()) {
            keys.add(matcher.group());
        }
        return keys;
    }

    public String publicUrlForObject(String objectKey) {
        return storage.publicUrl(objectKey);
    }

    public String imagePrefix() {
        return storage.imagePrefix();
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to read image bytes");
        }
    }

    private static String calculateSha256(byte[] data) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(data);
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
        long maxFileSize = storage.maxFileSize();
        if (file.getSize() > maxFileSize) {
            throw new BusinessException(
                    ResultCode.BAD_REQUEST, "Image size cannot exceed " + (maxFileSize / 1024 / 1024) + "MB");
        }
        String extension = resolveExtension(sanitizeFilename(file.getOriginalFilename()), contentType);
        if (!ALLOWED_EXTENSIONS_BY_CONTENT_TYPE
                .getOrDefault(contentType, Set.of())
                .contains(extension)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image extension does not match content type");
        }
        if (!matchesImageSignature(file, contentType)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Image file content is invalid");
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
        filename = filename.replaceAll("[\\r\\n\\[\\]()<>]", "_").replaceAll("[^A-Za-z0-9._-]", "_");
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
            case "image/png" -> hasPrefix(actual, new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
            case "image/gif" -> hasAsciiPrefix(actual, "GIF87a") || hasAsciiPrefix(actual, "GIF89a");
            case "image/webp" -> actual.length >= 12
                    && hasAsciiPrefix(actual, "RIFF")
                    && actual[8] == 'W'
                    && actual[9] == 'E'
                    && actual[10] == 'B'
                    && actual[11] == 'P';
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
}
