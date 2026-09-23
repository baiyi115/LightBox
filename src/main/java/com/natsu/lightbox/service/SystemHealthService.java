package com.natsu.lightbox.service;

import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.EffectiveAiConfig;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.storage.LocalStorageProperties;
import com.natsu.lightbox.service.storage.MinioProperties;
import com.natsu.lightbox.service.storage.StorageProperties;
import com.natsu.lightbox.vo.SystemHealthResponse;
import com.natsu.lightbox.vo.SystemHealthResponse.DependencyHealth;
import io.minio.BucketExistsArgs;
import io.minio.MinioClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class SystemHealthService {

    private static final String UP = "UP";
    private static final String DOWN = "DOWN";
    private static final String DISABLED = "DISABLED";
    private static final String NOT_CONFIGURED = "NOT_CONFIGURED";

    private final DataSource dataSource;
    private final StringRedisTemplate redisTemplate;
    private final MinioClient minioClient;
    private final MinioProperties minioProperties;
    private final LocalStorageProperties localStorageProperties;
    private final StorageProperties storageProperties;
    private final AiProperties aiProperties;
    private final AiConfigService aiConfigService;

    public SystemHealthService(DataSource dataSource,
                               StringRedisTemplate redisTemplate,
                               MinioClient minioClient,
                               MinioProperties minioProperties,
                               AiProperties aiProperties) {
        this(dataSource, redisTemplate, minioClient, minioProperties, null, null, aiProperties, null);
    }

    @Autowired
    public SystemHealthService(DataSource dataSource,
                               StringRedisTemplate redisTemplate,
                               @Autowired(required = false) MinioClient minioClient,
                               @Autowired(required = false) MinioProperties minioProperties,
                               @Autowired(required = false) LocalStorageProperties localStorageProperties,
                               @Autowired(required = false) StorageProperties storageProperties,
                               AiProperties aiProperties,
                               @Autowired(required = false) AiConfigService aiConfigService) {
        this.dataSource = dataSource;
        this.redisTemplate = redisTemplate;
        this.minioClient = minioClient;
        this.minioProperties = minioProperties;
        this.localStorageProperties = localStorageProperties;
        this.storageProperties = storageProperties;
        this.aiConfigService = aiConfigService;
        this.aiProperties = aiProperties;
    }

    public SystemHealthResponse check() {
        List<DependencyHealth> dependencies = new ArrayList<>();
        dependencies.add(checkDatabase());
        dependencies.add(checkRedis());
        dependencies.add(checkStorage());
        dependencies.add(checkAi());

        boolean allAvailable = dependencies.stream()
            .allMatch(item -> UP.equals(item.getStatus()) || DISABLED.equals(item.getStatus()));

        return SystemHealthResponse.builder()
            .status(allAvailable ? UP : DOWN)
            .checkedAt(LocalDateTime.now())
            .dependencies(dependencies)
            .build();
    }

    private DependencyHealth checkDatabase() {
        try (Connection connection = dataSource.getConnection()) {
            return dependency("database", connection.isValid(2) ? UP : DOWN, null);
        } catch (Exception ex) {
            return dependency("database", DOWN, ex.getMessage());
        }
    }

    private DependencyHealth checkRedis() {
        RedisConnectionFactory connectionFactory = redisTemplate.getConnectionFactory();
        if (connectionFactory == null) {
            return dependency("redis", DOWN, "connection factory is not configured");
        }
        try (RedisConnection connection = connectionFactory.getConnection()) {
            String pong = connection.ping();
            return dependency("redis", "PONG".equalsIgnoreCase(pong) ? UP : DOWN, null);
        } catch (Exception ex) {
            return dependency("redis", DOWN, ex.getMessage());
        }
    }

    private DependencyHealth checkAi() {
        if (aiConfigService != null) {
            EffectiveAiConfig config = aiConfigService.getEffectiveConfig();
            if (!config.isEnabled()) {
                return dependency("ai", DISABLED, null);
            }
            if (!config.isConfigured()) {
                return dependency("ai", NOT_CONFIGURED, "base-url, api-key or model is blank");
            }
            return dependency("ai", UP, config.getModel());
        }
        if (!aiProperties.isEnabled()) {
            return dependency("ai", DISABLED, null);
        }
        if (isBlank(aiProperties.getBaseUrl()) || isBlank(aiProperties.getApiKey()) || isBlank(aiProperties.getModel())) {
            return dependency("ai", NOT_CONFIGURED, "base-url, api-key or model is blank");
        }
        return dependency("ai", UP, aiProperties.getModel());
    }

    private DependencyHealth checkStorage() {
        if (minioClient != null && (storageProperties == null || storageProperties.isMinio())) {
            return checkMinio();
        }
        return checkLocalStorage();
    }

    private DependencyHealth checkLocalStorage() {
        String name = minioClient != null ? "minio" : "storage";
        try {
            String uploadDir = localStorageProperties != null ? localStorageProperties.uploadDir() : "./uploads";
            Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
            if (!Files.exists(root)) {
                Files.createDirectories(root);
            }
            boolean writable = Files.isWritable(root);
            long usableSpaceMb = Files.getFileStore(root).getUsableSpace() / 1024 / 1024;
            return dependency(name, writable ? UP : DOWN,
                writable ? "local: " + usableSpaceMb + "MB available" : "upload directory is not writable");
        } catch (Exception ex) {
            return dependency(name, DOWN, ex.getMessage());
        }
    }

    private DependencyHealth checkMinio() {
        if (minioProperties == null
            || isBlank(minioProperties.endpoint()) || isBlank(minioProperties.accessKey())
            || isBlank(minioProperties.secretKey()) || isBlank(minioProperties.bucket())) {
            return dependency("minio", NOT_CONFIGURED, "endpoint, credentials or bucket is blank");
        }
        try {
            boolean exists = minioClient.bucketExists(BucketExistsArgs.builder()
                .bucket(minioProperties.bucket())
                .build());
            return dependency("minio", exists ? UP : DOWN, exists ? minioProperties.bucket() : "bucket missing");
        } catch (Exception ex) {
            return dependency("minio", DOWN, ex.getMessage());
        }
    }

    private DependencyHealth dependency(String name, String status, String message) {
        return DependencyHealth.builder()
            .name(name)
            .status(status)
            .message(message)
            .build();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
