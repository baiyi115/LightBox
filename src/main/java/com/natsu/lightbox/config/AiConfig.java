package com.natsu.lightbox.config;

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.OpenAiCompatibleClient;
import com.natsu.lightbox.service.storage.MinioProperties;
import io.minio.MinioClient;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.client.RestClient;
import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration
@EnableConfigurationProperties({AiProperties.class, MinioProperties.class})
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

    @Bean("aiTaskExecutor")
    public Executor aiTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("lightbox-ai-");
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(32);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setKeepAliveSeconds(60);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }

    @Bean
    public MinioClient minioClient(MinioProperties minioProperties) {
        return MinioClient.builder()
            .endpoint(minioProperties.endpoint())
            .credentials(minioProperties.accessKey(), minioProperties.secretKey())
            .build();
    }
}
