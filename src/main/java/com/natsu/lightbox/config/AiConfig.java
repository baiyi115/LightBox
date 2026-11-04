package com.natsu.lightbox.config;

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.ai.OpenAiCompatibleClient;
import com.natsu.lightbox.service.ai.OpenAiCompatibleEmbeddingClient;
import com.natsu.lightbox.service.storage.MinioProperties;
import io.minio.MinioClient;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {

    @Bean
    public RestClient aiRestClient(AiProperties aiProperties) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) aiProperties.getConnectTimeout().toMillis());
        requestFactory.setReadTimeout((int) aiProperties.getReadTimeout().toMillis());
        return RestClient.builder()
            .baseUrl(aiProperties.getBaseUrl())
            .requestFactory(requestFactory)
            .build();
    }

    @Bean
    public OpenAiCompatibleClient aiClient(RestClient aiRestClient,
                                           AiConfigService aiConfigService,
                                           AiProperties aiProperties,
                                           ObjectMapper objectMapper) {
        return new OpenAiCompatibleClient(aiRestClient, aiConfigService, aiProperties, objectMapper);
    }

    @Bean
    public EmbeddingClient embeddingClient(RestClient aiRestClient,
                                           AiConfigService aiConfigService,
                                           AiProperties aiProperties,
                                           ObjectMapper objectMapper) {
        return new OpenAiCompatibleEmbeddingClient(aiRestClient, aiConfigService, aiProperties, objectMapper);
    }

    @Bean("aiTaskExecutor")
    public Executor aiTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("lightbox-ai-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        // Keep the queue small so maxPoolSize is actually reachable: with a large
        // queue the pool never grows past corePoolSize, and overflow must reject
        // (never CallerRuns — that would run a multi-minute agent turn on the
        // Tomcat request thread and block the SSE handshake).
        executor.setQueueCapacity(8);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setKeepAliveSeconds(60);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.initialize();
        return executor;
    }

    @Bean("aiAnswerExecutor")
    public Executor aiAnswerExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("lightbox-answer-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(8);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        executor.initialize();
        return executor;
    }

    @Configuration
    @ConditionalOnProperty(name = "lightbox.storage.type", havingValue = "minio")
    @EnableConfigurationProperties(MinioProperties.class)
    static class MinioStorageConfig {
        @Bean
        public MinioClient minioClient(MinioProperties minioProperties) {
            return MinioClient.builder()
                .endpoint(minioProperties.endpoint())
                .credentials(minioProperties.accessKey(), minioProperties.secretKey())
                .build();
        }

        @Bean
        public com.natsu.lightbox.service.storage.ObjectStorage minioObjectStorage(
                MinioClient minioClient, MinioProperties minioProperties) {
            return new com.natsu.lightbox.service.storage.MinioObjectStorage(minioClient, minioProperties);
        }
    }
}
