package com.natsu.lightbox.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.AdminAiConfigTestRequest;
import com.natsu.lightbox.dto.AdminAiConfigUpdateRequest;
import com.natsu.lightbox.entity.AiConfigEntity;
import com.natsu.lightbox.mapper.AiConfigMapper;
import com.natsu.lightbox.vo.AdminAiConfigResponse;
import com.natsu.lightbox.vo.AdminAiConfigTestResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AiConfigServiceTest {

    @Mock
    private AiConfigMapper aiConfigMapper;

    private AiProperties aiProperties;
    private AiConfigService aiConfigService;

    @BeforeEach
    void setUp() {
        aiProperties = new AiProperties();
        aiProperties.setEnabled(true);
        aiProperties.setBaseUrl("https://fallback.api.openai.com/v1");
        aiProperties.setApiKey("sk-fallback-key-123456");
        aiProperties.setModel("gpt-3.5-turbo");
        aiConfigService = new AiConfigService(aiConfigMapper, aiProperties);
    }

    @Test
    void getEffectiveConfigShouldFallbackToPropertiesWhenDatabaseEntityIsNull() {
        when(aiConfigMapper.selectById(1L)).thenReturn(null);

        EffectiveAiConfig config = aiConfigService.getEffectiveConfig();

        assertThat(config.isEnabled()).isTrue();
        assertThat(config.getBaseUrl()).isEqualTo("https://fallback.api.openai.com/v1");
        assertThat(config.getApiKey()).isEqualTo("sk-fallback-key-123456");
        assertThat(config.getModel()).isEqualTo("gpt-3.5-turbo");
        assertThat(config.getDailyFreeQuota()).isEqualTo(50);
    }

    @Test
    void getEffectiveConfigShouldPreferDatabaseEntity() {
        AiConfigEntity entity = AiConfigEntity.builder()
                .id(1L)
                .baseUrl("https://custom.ai.com/v1")
                .apiKey("sk-custom-secret-key-789")
                .model("deepseek-chat")
                .enabled(false)
                .dailyFreeQuota(100)
                .build();
        when(aiConfigMapper.selectById(1L)).thenReturn(entity);

        EffectiveAiConfig config = aiConfigService.getEffectiveConfig();

        assertThat(config.isEnabled()).isFalse();
        assertThat(config.getBaseUrl()).isEqualTo("https://custom.ai.com/v1");
        assertThat(config.getApiKey()).isEqualTo("sk-custom-secret-key-789");
        assertThat(config.getModel()).isEqualTo("deepseek-chat");
        assertThat(config.getDailyFreeQuota()).isEqualTo(100);
    }

    @Test
    void getEffectiveConfigShouldReadTheRowOnceWithinTheTtl() {
        when(aiConfigMapper.selectById(1L)).thenReturn(null);

        aiConfigService.getEffectiveConfig();
        aiConfigService.getEffectiveConfig();

        verify(aiConfigMapper, times(1)).selectById(1L);
    }

    @Test
    void getAdminConfigShouldReturnMaskedApiKey() {
        AiConfigEntity entity = AiConfigEntity.builder()
                .id(1L)
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-1234567890abcdef")
                .model("gpt-4o")
                .enabled(true)
                .dailyFreeQuota(30)
                .updatedBy(10L)
                .updatedAt(LocalDateTime.now())
                .build();
        when(aiConfigMapper.selectById(1L)).thenReturn(entity);

        AdminAiConfigResponse adminConfig = aiConfigService.getAdminConfig();

        assertThat(adminConfig.getBaseUrl()).isEqualTo("https://api.openai.com/v1");
        assertThat(adminConfig.getApiKey()).isEqualTo("sk-****cdef");
        assertThat(adminConfig.getModel()).isEqualTo("gpt-4o");
        assertThat(adminConfig.getDailyFreeQuota()).isEqualTo(30);
        assertThat(adminConfig.getConfigured()).isTrue();
    }

    @Test
    void updateConfigShouldPreserveExistingKeyWhenMaskedKeyIsProvided() {
        AiConfigEntity existing = AiConfigEntity.builder()
                .id(1L)
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-original-secret-key")
                .model("gpt-4o-mini")
                .enabled(true)
                .dailyFreeQuota(50)
                .build();
        when(aiConfigMapper.selectById(1L)).thenReturn(existing);

        AdminAiConfigUpdateRequest updateRequest = AdminAiConfigUpdateRequest.builder()
                .baseUrl("https://new-url.com/v1")
                .apiKey("sk-****key")
                .model("new-model")
                .embeddingModel("text-embedding-3-large")
                .vectorSearchEnabled(false)
                .enabled(false)
                .dailyFreeQuota(0)
                .build();

        aiConfigService.updateConfig(1L, updateRequest);

        assertThat(existing.getBaseUrl()).isEqualTo("https://new-url.com/v1");
        assertThat(existing.getModel()).isEqualTo("new-model");
        assertThat(existing.getEmbeddingModel()).isEqualTo("text-embedding-3-large");
        assertThat(existing.getVectorSearchEnabled()).isFalse();
        assertThat(existing.getApiKey()).isEqualTo("sk-original-secret-key");
        assertThat(existing.getEnabled()).isFalse();
        assertThat(existing.getDailyFreeQuota()).isEqualTo(0);
        verify(aiConfigMapper).updateById(existing);
    }

    @Test
    void testConnectionShouldFailFastWhenFieldsAreMissing() {
        when(aiConfigMapper.selectById(1L)).thenReturn(null);
        aiProperties.setApiKey("");

        AdminAiConfigTestRequest request = AdminAiConfigTestRequest.builder()
                .baseUrl("")
                .apiKey("")
                .model("")
                .build();
        AdminAiConfigTestResponse response = aiConfigService.testConnection(request);

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getMessage()).contains("未配置完整");
    }

    @Test
    void testEmbeddingConnectionShouldFailFastWhenEmbeddingModelMissing() {
        when(aiConfigMapper.selectById(1L)).thenReturn(null);
        aiProperties.setEmbeddingModel("");

        AdminAiConfigTestRequest request = AdminAiConfigTestRequest.builder()
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-123456")
                .testType("embedding")
                .embeddingModel("")
                .build();
        AdminAiConfigTestResponse response = aiConfigService.testConnection(request);

        assertThat(response.getSuccess()).isFalse();
        assertThat(response.getMessage()).contains("模型名称未配置完整");
    }

    @Test
    void updateConfigShouldSaveCustomEmbeddingEndpointAndApiKey() {
        AiConfigEntity existing = AiConfigEntity.builder()
                .id(1L)
                .baseUrl("https://api.deepseek.com/v1")
                .apiKey("sk-deepseek-key")
                .model("deepseek-chat")
                .enabled(true)
                .dailyFreeQuota(50)
                .build();
        when(aiConfigMapper.selectById(1L)).thenReturn(existing);

        AdminAiConfigUpdateRequest updateRequest = AdminAiConfigUpdateRequest.builder()
                .baseUrl("https://api.deepseek.com/v1")
                .apiKey("sk-****key")
                .model("deepseek-chat")
                .embeddingModel("BAAI/bge-m3")
                .embeddingBaseUrl("https://api.siliconflow.cn/v1")
                .embeddingApiKey("sk-siliconflow-key")
                .vectorSearchEnabled(true)
                .enabled(true)
                .dailyFreeQuota(50)
                .build();

        aiConfigService.updateConfig(1L, updateRequest);

        assertThat(existing.getEmbeddingModel()).isEqualTo("BAAI/bge-m3");
        assertThat(existing.getEmbeddingBaseUrl()).isEqualTo("https://api.siliconflow.cn/v1");
        assertThat(existing.getEmbeddingApiKey()).isEqualTo("sk-siliconflow-key");
        verify(aiConfigMapper).updateById(existing);
    }

    @Test
    void resolveEndpointShouldFormatUrlCorrectly() {
        assertThat(AiConfigService.resolveEndpoint("https://api.openai.com/v1"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");
        assertThat(AiConfigService.resolveEndpoint("https://api.openai.com/v1/"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");
        assertThat(AiConfigService.resolveEndpoint("https://api.openai.com/v1/chat/completions"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");
    }
}
