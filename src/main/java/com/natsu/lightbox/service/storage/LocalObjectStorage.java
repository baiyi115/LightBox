package com.natsu.lightbox.service.storage;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

/** Object storage on the local filesystem, rooted at {@code lightbox.storage.local.upload-dir}. */
public class LocalObjectStorage implements ObjectStorage {

    private static final Logger log = LoggerFactory.getLogger(LocalObjectStorage.class);
    private static final Set<String> SERVABLE_CONTENT_TYPES =
            Set.of("image/jpeg", "image/png", "image/gif", "image/webp");

    private final LocalStorageProperties properties;

    public LocalObjectStorage(LocalStorageProperties properties) {
        this.properties = properties;
    }

    @Override
    public boolean isLocal() {
        return true;
    }

    @Override
    public String imagePrefix() {
        return properties.imagePrefix();
    }

    @Override
    public String publicUrl(String objectKey) {
        return ObjectStorage.trimTrailingSlash(properties.publicUrl()) + "/" + objectKey;
    }

    @Override
    public long maxFileSize() {
        return properties.maxFileSize();
    }

    @Override
    public void put(String objectKey, byte[] bytes, String contentType) {
        Path target = resolve(objectKey);
        try {
            Files.createDirectories(target.getParent());
            if (!Files.exists(target)) {
                Files.write(target, bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            }
        } catch (IOException ex) {
            log.error("Failed to store object at {}", target, ex);
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to upload image");
        }
    }

    @Override
    public StoredImage open(String objectKey) {
        Path target = resolve(objectKey);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw notFound();
        }
        String contentType = probeContentType(target);
        if (!SERVABLE_CONTENT_TYPES.contains(contentType)) {
            throw notFound();
        }
        try {
            return new StoredImage(
                    Files.newInputStream(target, StandardOpenOption.READ), contentType, Files.size(target));
        } catch (IOException ex) {
            throw notFound();
        }
    }

    @Override
    public List<String> list(String prefix) {
        return listInternal(prefix, false);
    }

    @Override
    public List<String> listStrict(String prefix) {
        return listInternal(prefix, true);
    }

    private List<String> listInternal(String prefix, boolean strict) {
        if (!StringUtils.hasText(prefix)) {
            return List.of();
        }
        Path root = uploadRoot();
        Path prefixDir = root.resolve(ObjectStorage.normalizePrefix(prefix)).normalize();
        if (!prefixDir.startsWith(root) || !Files.exists(prefixDir)) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(prefixDir)) {
            stream.filter(Files::isRegularFile)
                    .forEach(path -> keys.add(root.relativize(path).toString().replace('\\', '/')));
        } catch (IOException ex) {
            if (strict) {
                throw new IllegalStateException("Cannot enumerate resource manifest", ex);
            }
            log.warn("Failed to list local files by prefix={}", prefix, ex);
        }
        Collections.sort(keys);
        return keys;
    }

    @Override
    public void deleteByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return;
        }
        Path root = uploadRoot();
        Path targetDir = root.resolve(ObjectStorage.normalizePrefix(prefix)).normalize();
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
    }

    @Override
    public void deleteAll(Collection<String> objectKeys) {
        Path root = uploadRoot();
        for (String key : objectKeys) {
            if (!StringUtils.hasText(key)) {
                continue;
            }
            try {
                Path target = root.resolve(ObjectStorage.normalizePrefix(key).replaceAll("/$", ""))
                        .normalize();
                if (target.startsWith(root) && Files.isRegularFile(target)) {
                    Files.deleteIfExists(target);
                }
            } catch (Exception ex) {
                log.warn("Failed to delete local object key {}", key, ex);
            }
        }
    }

    @Override
    public void deleteStrict(String objectKey) {
        try {
            Files.deleteIfExists(resolve(objectKey));
        } catch (Exception ex) {
            throw new IllegalStateException("Image deletion failed", ex);
        }
    }

    @Override
    public Map<String, String> copyByPrefix(String sourcePrefix, String targetPrefix) {
        if (!StringUtils.hasText(sourcePrefix) || !StringUtils.hasText(targetPrefix)) {
            return Map.of();
        }
        String from = ObjectStorage.normalizePrefix(sourcePrefix);
        String to = ObjectStorage.normalizePrefix(targetPrefix);
        Path root = uploadRoot();
        Map<String, String> copied = new LinkedHashMap<>();
        for (String sourceKey : list(from)) {
            if (!sourceKey.startsWith(from)) {
                continue;
            }
            String targetKey = to + sourceKey.substring(from.length());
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
        return Map.copyOf(copied);
    }

    @Override
    public void copyStrict(String sourceKey, String targetKey) {
        try {
            Path destination = resolve(targetKey);
            Files.createDirectories(destination.getParent());
            Files.copy(resolve(sourceKey), destination, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ex) {
            throw new IllegalStateException("Image copy failed", ex);
        }
    }

    private Path uploadRoot() {
        Path root = Paths.get(properties.uploadDir()).toAbsolutePath().normalize();
        try {
            if (!Files.exists(root)) {
                Files.createDirectories(root);
            }
        } catch (IOException ex) {
            log.error("Failed to initialize upload root directory {}", root, ex);
        }
        return root;
    }

    private Path resolve(String objectKey) {
        Path root = uploadRoot();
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

    private static String probeContentType(Path path) {
        try {
            String probed = Files.probeContentType(path);
            if (StringUtils.hasText(probed)) {
                return probed.toLowerCase(Locale.ROOT);
            }
        } catch (IOException ignored) {
            // Fall back to the extension below.
        }
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
    }

    private static BusinessException notFound() {
        return new BusinessException(ResultCode.NOT_FOUND, "Image not found");
    }
}
