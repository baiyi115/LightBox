package com.natsu.lightbox.config;

import com.natsu.lightbox.service.storage.LocalObjectStorage;
import com.natsu.lightbox.service.storage.LocalStorageProperties;
import com.natsu.lightbox.service.storage.ObjectStorage;
import com.natsu.lightbox.service.storage.StorageProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Picks the one {@link ObjectStorage} the application uses. The MinIO variant is
 * declared next to its client in {@link AiConfig.MinioStorageConfig}, which is
 * itself conditional on the same property.
 */
@Configuration
@EnableConfigurationProperties({StorageProperties.class, LocalStorageProperties.class})
public class StorageConfig {

    @Bean
    @ConditionalOnProperty(name = "lightbox.storage.type", havingValue = "local", matchIfMissing = true)
    public ObjectStorage localObjectStorage(LocalStorageProperties properties) {
        return new LocalObjectStorage(properties);
    }
}
