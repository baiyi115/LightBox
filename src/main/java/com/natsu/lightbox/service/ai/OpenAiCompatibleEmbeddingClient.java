package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Slf4j
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

    private final RestClient restClient;
    private final AiConfigService aiConfigService;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleEmbeddingClient(RestClient restClient,
                                           AiConfigService aiConfigService,
                                           AiProperties aiProperties,
                                           ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.aiConfigService = aiConfigService;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean isAvailable() {
        if (!aiProperties.isVectorSearchEnabled()) {
            return false;
        }
        EffectiveAiConfig config = resolveConfig();
        if (config == null) {
            return false;
        }
        return StringUtils.hasText(config.getEffectiveEmbeddingBaseUrl())
            && StringUtils.hasText(config.getEffectiveEmbeddingApiKey());
    }

    @Override
    public List<Float> embed(String text) {
        if (!StringUtils.hasText(text)) {
            return List.of();
        }
        List<List<Float>> batch = embedBatch(List.of(text));
        return batch.isEmpty() ? List.of() : batch.get(0);
    }

    @Override
    public List<List<Float>> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty() || !isAvailable()) {
            return List.of();
        }

        EffectiveAiConfig config = resolveConfig();
        String embeddingModel = StringUtils.hasText(aiProperties.getEmbeddingModel())
            ? aiProperties.getEmbeddingModel()
            : "text-embedding-3-small";

        String baseUrl = config != null ? config.getEffectiveEmbeddingBaseUrl() : aiProperties.getBaseUrl();
        String apiKey = config != null ? config.getEffectiveEmbeddingApiKey() : aiProperties.getApiKey();
        String endpoint = resolveEmbeddingEndpoint(baseUrl);
        Map<String, Object> body = new HashMap<>();
        body.put("model", embeddingModel);
        body.put("input", texts.size() == 1 ? texts.get(0) : texts);

        try {
            JsonNode response = restClient.post()
                .uri(endpoint)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

            if (response == null || !response.has("data")) {
                log.warn("Embedding API response has no data node");
                return List.of();
            }

            JsonNode dataNode = response.get("data");
            if (!dataNode.isArray()) {
                return List.of();
            }

            List<List<Float>> result = new ArrayList<>();
            for (JsonNode item : dataNode) {
                JsonNode embeddingNode = item.get("embedding");
                if (embeddingNode != null && embeddingNode.isArray()) {
                    List<Float> vector = new ArrayList<>(embeddingNode.size());
                    for (JsonNode val : embeddingNode) {
                        vector.add((float) val.asDouble());
                    }
                    result.add(vector);
                }
            }
            return result;
        } catch (Exception ex) {
            log.warn("Failed to fetch embeddings from {}: {}", endpoint, ex.getMessage());
            return List.of();
        }
    }

    public static String resolveEmbeddingEndpoint(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) {
            return "/embeddings";
        }
        String trimmed = baseUrl.trim();
        if (trimmed.endsWith("/embeddings")) {
            return trimmed;
        }
        if (trimmed.endsWith("/chat/completions")) {
            return trimmed.substring(0, trimmed.length() - "/chat/completions".length()) + "/embeddings";
        }
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + "/embeddings";
    }

    private EffectiveAiConfig resolveConfig() {
        EffectiveAiConfig config = null;
        if (aiConfigService != null) {
            try {
                config = aiConfigService.getEffectiveConfig();
            } catch (Exception ex) {
                log.debug("Falling back to application properties for AI config", ex);
            }
        }
        if (config == null) {
            config = EffectiveAiConfig.builder()
                .baseUrl(aiProperties.getBaseUrl())
                .apiKey(aiProperties.getApiKey())
                .model(aiProperties.getModel())
                .embeddingBaseUrl(aiProperties.getEmbeddingBaseUrl())
                .embeddingApiKey(aiProperties.getEmbeddingApiKey())
                .enabled(aiProperties.isEnabled())
                .build();
        }
        // Embedding settings supplied through the environment outrank the
        // chat config: they commonly point at a different provider, and the
        // admin-configured row only carries chat credentials.
        if (StringUtils.hasText(aiProperties.getEmbeddingBaseUrl())) {
            config = config.toBuilder().embeddingBaseUrl(aiProperties.getEmbeddingBaseUrl()).build();
        }
        if (StringUtils.hasText(aiProperties.getEmbeddingApiKey())) {
            config = config.toBuilder().embeddingApiKey(aiProperties.getEmbeddingApiKey()).build();
        }
        return config;
    }
}
