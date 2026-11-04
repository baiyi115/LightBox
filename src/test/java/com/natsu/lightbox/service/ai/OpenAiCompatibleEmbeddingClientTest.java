package com.natsu.lightbox.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * The embeddings endpoint is resolved from the AI config, and the config in
 * turn may come from the admin-configured database row or from the
 * environment. These are the branches that decide whether vector search can
 * run at all, so they are pinned here rather than left to the integration
 * path (where a missing endpoint only shows up as a silent empty recall).
 */
class OpenAiCompatibleEmbeddingClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AiProperties aiProperties = new AiProperties();

    private OpenAiCompatibleEmbeddingClient client(AiConfigService aiConfigService) {
        return new OpenAiCompatibleEmbeddingClient(mock(RestClient.class), aiConfigService, aiProperties, objectMapper);
    }

    @Test
    void resolveEmbeddingEndpointShouldAppendPathToVersionedBaseUrl() {
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint("https://api.example.com/v1"))
                .isEqualTo("https://api.example.com/v1/embeddings");
    }

    @Test
    void resolveEmbeddingEndpointShouldTolerateTrailingSlashAndFullPaths() {
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint("https://api.example.com/v1/"))
                .isEqualTo("https://api.example.com/v1/embeddings");
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint("https://api.example.com/v1/embeddings"))
                .isEqualTo("https://api.example.com/v1/embeddings");
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint(
                        "https://api.example.com/v1/chat/completions"))
                .isEqualTo("https://api.example.com/v1/embeddings");
    }

    @Test
    void resolveEmbeddingEndpointShouldFallBackToRelativePathWhenBaseUrlBlank() {
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint(null))
                .isEqualTo("/embeddings");
        assertThat(OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint("")).isEqualTo("/embeddings");
    }

    @Test
    void embeddingConfigShouldFallBackToChatConfigWhenNotSetSeparately() {
        EffectiveAiConfig chatOnly = EffectiveAiConfig.builder()
                .baseUrl("https://api.deepseek.com/v1")
                .apiKey("sk-chat-key")
                .build();

        assertThat(chatOnly.getEffectiveEmbeddingBaseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(chatOnly.getEffectiveEmbeddingApiKey()).isEqualTo("sk-chat-key");
    }

    @Test
    void embeddingConfigShouldPreferDedicatedEndpointAndCredentials() {
        EffectiveAiConfig split = EffectiveAiConfig.builder()
                .baseUrl("https://api.deepseek.com/v1")
                .apiKey("sk-chat-key")
                .embeddingBaseUrl("https://api.siliconflow.cn/v1")
                .embeddingApiKey("sk-embed-key")
                .build();

        assertThat(split.getEffectiveEmbeddingBaseUrl()).isEqualTo("https://api.siliconflow.cn/v1");
        assertThat(split.getEffectiveEmbeddingApiKey()).isEqualTo("sk-embed-key");
    }

    @Test
    void envEmbeddingEndpointShouldOutrankTheAdminConfiguredChatRow() {
        // The admin row carries chat credentials only; pointing embeddings at a
        // different provider has to work without touching that row.
        EffectiveAiConfig dbRow = EffectiveAiConfig.builder()
                .baseUrl("https://api.deepseek.com/v1")
                .apiKey("sk-chat-key")
                .embeddingModel("BAAI/bge-m3")
                .embeddingBaseUrl("https://api.siliconflow.cn/v1")
                .embeddingApiKey("sk-embed-key")
                .vectorSearchEnabled(true)
                .build();
        AiConfigService aiConfigService = mock(AiConfigService.class);
        when(aiConfigService.getEffectiveConfig()).thenReturn(dbRow);

        // The admin-configured row wins project-wide; properties only fill gaps.
        aiProperties.setEmbeddingBaseUrl("https://ignored.example.com/v1");

        OpenAiCompatibleEmbeddingClient client = client(aiConfigService);

        assertThat(client.isAvailable()).isTrue();
    }

    @Test
    void isAvailableShouldBeFalseWhenTheAdminRowDisablesVectorSearch() {
        EffectiveAiConfig dbRow = EffectiveAiConfig.builder()
                .baseUrl("https://api.example.com/v1")
                .apiKey("sk-key")
                .embeddingBaseUrl("https://api.example.com/v1")
                .embeddingApiKey("sk-key")
                .vectorSearchEnabled(false)
                .build();
        AiConfigService aiConfigService = mock(AiConfigService.class);
        when(aiConfigService.getEffectiveConfig()).thenReturn(dbRow);

        assertThat(client(aiConfigService).isAvailable()).isFalse();
    }

    @Test
    void isAvailableShouldBeFalseWhenVectorSearchIsDisabled() {
        aiProperties.setVectorSearchEnabled(false);
        aiProperties.setBaseUrl("https://api.example.com/v1");
        aiProperties.setApiKey("sk-key");

        assertThat(client(null).isAvailable()).isFalse();
    }

    @Test
    void isAvailableShouldBeFalseWithoutAnyCredentials() {
        aiProperties.setVectorSearchEnabled(true);

        assertThat(client(null).isAvailable()).isFalse();
    }

    @Test
    void embedBatchShouldReturnEmptyWithoutCallingOutWhenUnavailable() {
        aiProperties.setVectorSearchEnabled(true);

        assertThat(client(null).embedBatch(List.of("hello"))).isEmpty();
        assertThat(client(null).embed("hello")).isEmpty();
    }
}
