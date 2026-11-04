package com.natsu.lightbox.service.storage;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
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
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

/** Object storage in a MinIO bucket, enabled by {@code lightbox.storage.type=minio}. */
public class MinioObjectStorage implements ObjectStorage {

    private static final Logger log = LoggerFactory.getLogger(MinioObjectStorage.class);
    private static final Set<String> SERVABLE_CONTENT_TYPES =
        Set.of("image/jpeg", "image/png", "image/gif", "image/webp");

    private final MinioClient client;
    private final MinioProperties properties;
    private final AtomicBoolean bucketReady = new AtomicBoolean();

    public MinioObjectStorage(MinioClient client, MinioProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Override
    public boolean isLocal() {
        return false;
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
        ensureBucketExists();
        try (InputStream inputStream = new ByteArrayInputStream(bytes)) {
            client.putObject(PutObjectArgs.builder()
                .bucket(properties.bucket())
                .object(objectKey)
                .stream(inputStream, bytes.length, -1)
                .contentType(contentType)
                .build());
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.INTERNAL_SERVER_ERROR, "Failed to upload image");
        }
    }

    @Override
    public StoredImage open(String objectKey) {
        try {
            StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                .bucket(properties.bucket())
                .object(objectKey)
                .build());
            if (!SERVABLE_CONTENT_TYPES.contains(stat.contentType())) {
                throw notFound();
            }
            GetObjectResponse stream = client.getObject(GetObjectArgs.builder()
                .bucket(properties.bucket())
                .object(objectKey)
                .build());
            return new StoredImage(stream, stat.contentType(), stat.size());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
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
        List<String> keys = new ArrayList<>();
        try {
            Iterable<Result<Item>> objects = client.listObjects(ListObjectsArgs.builder()
                .bucket(properties.bucket())
                .prefix(ObjectStorage.normalizePrefix(prefix))
                .recursive(true)
                .build());
            for (Result<Item> result : objects) {
                Item item = result.get();
                if (item != null && !item.isDir() && StringUtils.hasText(item.objectName())) {
                    keys.add(item.objectName());
                }
            }
        } catch (Exception ex) {
            if (strict) {
                throw new IllegalStateException("Cannot enumerate resource manifest", ex);
            }
            log.warn("Failed to list objects by prefix={}", prefix, ex);
        }
        return keys;
    }

    @Override
    public void deleteByPrefix(String prefix) {
        if (!StringUtils.hasText(prefix)) {
            return;
        }
        try {
            List<DeleteObject> batch = new ArrayList<>(1000);
            for (String objectKey : list(prefix)) {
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

    @Override
    public void deleteAll(Collection<String> objectKeys) {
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

    @Override
    public void deleteStrict(String objectKey) {
        try {
            client.removeObject(io.minio.RemoveObjectArgs.builder()
                .bucket(properties.bucket())
                .object(objectKey)
                .build());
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
        Map<String, String> copied = new LinkedHashMap<>();
        try {
            for (String sourceKey : list(from)) {
                if (!sourceKey.startsWith(from)) {
                    continue;
                }
                String targetKey = to + sourceKey.substring(from.length());
                try (GetObjectResponse stream = client.getObject(GetObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(sourceKey)
                    .build())) {
                    StatObjectResponse stat = client.statObject(StatObjectArgs.builder()
                        .bucket(properties.bucket())
                        .object(sourceKey)
                        .build());
                    client.putObject(PutObjectArgs.builder()
                        .bucket(properties.bucket())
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

    @Override
    public void copyStrict(String sourceKey, String targetKey) {
        try {
            StoredImage source = open(sourceKey);
            try (InputStream input = source.inputStream()) {
                client.putObject(PutObjectArgs.builder()
                    .bucket(properties.bucket())
                    .object(targetKey)
                    .stream(input, source.contentLength(), -1)
                    .contentType(source.contentType())
                    .build());
            }
        } catch (Exception ex) {
            throw new IllegalStateException("Image copy failed", ex);
        }
    }

    private void ensureBucketExists() {
        if (bucketReady.get()) {
            return;
        }
        try {
            boolean exists = client.bucketExists(BucketExistsArgs.builder()
                .bucket(properties.bucket())
                .build());
            if (!exists) {
                client.makeBucket(MakeBucketArgs.builder()
                    .bucket(properties.bucket())
                    .build());
            }
            bucketReady.set(true);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Image storage is unavailable");
        }
    }

    private void removeObjects(List<DeleteObject> objects) throws Exception {
        if (objects.isEmpty()) {
            return;
        }
        Iterable<Result<DeleteError>> results = client.removeObjects(RemoveObjectsArgs.builder()
            .bucket(properties.bucket())
            .objects(List.copyOf(objects))
            .build());
        for (Result<DeleteError> result : results) {
            result.get();
        }
        objects.clear();
    }

    private static BusinessException notFound() {
        return new BusinessException(ResultCode.NOT_FOUND, "Image not found");
    }
}
