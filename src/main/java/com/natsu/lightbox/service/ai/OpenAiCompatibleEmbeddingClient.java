package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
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

    public OpenAiCompatibleEmbeddingClient(
            RestClient restClient,
            AiConfigService aiConfigService,
            AiProperties aiProperties,
            ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.aiConfigService = aiConfigService;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public String indexSignature() {
        EffectiveAiConfig config = resolveConfig();
        String identity = config.getEffectiveEmbeddingBaseUrl() + "|" + config.getEmbeddingModel();
        return org.springframework.util.DigestUtils.md5DigestAsHex(
                identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Override
    public boolean isAvailable() {
        EffectiveAiConfig config = resolveConfig();
        if (config == null || !config.isVectorSearchEnabled()) {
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
        String embeddingModel = (config != null && StringUtils.hasText(config.getEmbeddingModel()))
                ? config.getEmbeddingModel()
                : (StringUtils.hasText(aiProperties.getEmbeddingModel())
                        ? aiProperties.getEmbeddingModel()
                        : "text-embedding-3-small");

        String baseUrl = config != null ? config.getEffectiveEmbeddingBaseUrl() : aiProperties.getBaseUrl();
        String apiKey = config != null ? config.getEffectiveEmbeddingApiKey() : aiProperties.getApiKey();
        String endpoint = resolveEmbeddingEndpoint(baseUrl);
        Map<String, Object> body = new HashMap<>();
        body.put("model", embeddingModel);
        body.put("input", texts.size() == 1 ? texts.get(0) : texts);

        try {
            JsonNode response = restClient
                    .post()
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

    /**
     * AiConfigService already applies the project-wide precedence — the
     * admin-configured ai_config row wins, application properties are the
     * fallback — for the chat and the embedding settings alike, so there is
     * nothing to overlay here. The builder below only covers the case where no
     * AiConfigService is available at all.
     */
    private EffectiveAiConfig resolveConfig() {
        if (aiConfigService != null) {
            try {
                return aiConfigService.getEffectiveConfig();
            } catch (Exception ex) {
                log.debug("Falling back to application properties for AI config", ex);
            }
        }
        return EffectiveAiConfig.builder()
                .baseUrl(aiProperties.getBaseUrl())
                .apiKey(aiProperties.getApiKey())
                .model(aiProperties.getModel())
                .embeddingModel(aiProperties.getEmbeddingModel())
                .embeddingBaseUrl(aiProperties.getEmbeddingBaseUrl())
                .embeddingApiKey(aiProperties.getEmbeddingApiKey())
                .vectorSearchEnabled(aiProperties.isVectorSearchEnabled())
                .enabled(aiProperties.isEnabled())
                .build();
    }
}
