package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.vo.SystemHealthResponse;
import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class SystemHealthServiceTest {

    @Mock
    private DataSource dataSource;
    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ElasticsearchOperations elasticsearchOperations;
    @Mock
    private Connection connection;
    @Mock
    private RedisConnectionFactory redisConnectionFactory;
    @Mock
    private RedisConnection redisConnection;
    @Mock
    private IndexOperations indexOperations;

    private AiProperties aiProperties;
    private SystemHealthService systemHealthService;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiProperties.setBaseUrl("https://api.example.com");
        aiProperties.setApiKey("key");
        aiProperties.setModel("model");
        systemHealthService = new SystemHealthService(
            dataSource, redisTemplate, elasticsearchOperations, aiProperties);
    }

    @Test
    void checkShouldReportUpWhenDependenciesAreAvailable() throws Exception {
        mockHealthyInfrastructure();

        SystemHealthResponse response = systemHealthService.check();

        assertThat(response.getStatus()).isEqualTo("UP");
        assertThat(response.getDependencies()).extracting("name")
            .containsExactly("database", "redis", "elasticsearch", "ai");
        assertThat(response.getDependencies()).extracting("status")
            .containsExactly("UP", "UP", "UP", "UP");
    }

    @Test
    void checkShouldReportDownButNotThrowWhenDependencyFails() throws Exception {
        when(dataSource.getConnection()).thenThrow(new IllegalStateException("db unavailable"));
        when(redisTemplate.getConnectionFactory()).thenReturn(redisConnectionFactory);
        when(redisConnectionFactory.getConnection()).thenReturn(redisConnection);
        when(redisConnection.ping()).thenReturn("PONG");
        when(elasticsearchOperations.indexOps(NoteDocument.class)).thenReturn(indexOperations);
        when(indexOperations.exists()).thenReturn(true);

        SystemHealthResponse response = systemHealthService.check();

        assertThat(response.getStatus()).isEqualTo("DOWN");
        assertThat(response.getDependencies().get(0).getStatus()).isEqualTo("DOWN");
        assertThat(response.getDependencies().get(0).getMessage()).contains("db unavailable");
    }

    @Test
    void checkShouldReportAiNotConfiguredWhenRequiredSettingsAreBlank() throws Exception {
        mockHealthyInfrastructure();
        aiProperties.setApiKey(" ");

        SystemHealthResponse response = systemHealthService.check();

        assertThat(response.getStatus()).isEqualTo("DOWN");
        assertThat(response.getDependencies().get(3).getName()).isEqualTo("ai");
        assertThat(response.getDependencies().get(3).getStatus()).isEqualTo("NOT_CONFIGURED");
    }

    private void mockHealthyInfrastructure() throws Exception {
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.isValid(2)).thenReturn(true);
        when(redisTemplate.getConnectionFactory()).thenReturn(redisConnectionFactory);
        when(redisConnectionFactory.getConnection()).thenReturn(redisConnection);
        when(redisConnection.ping()).thenReturn("PONG");
        when(elasticsearchOperations.indexOps(NoteDocument.class)).thenReturn(indexOperations);
        when(indexOperations.exists()).thenReturn(true);
    }
}
