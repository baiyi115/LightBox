package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.natsu.lightbox.dto.AdminAiConfigTestRequest;
import com.natsu.lightbox.dto.AdminAiConfigUpdateRequest;
import com.natsu.lightbox.entity.AiConfigEntity;
import com.natsu.lightbox.mapper.AiConfigMapper;
import com.natsu.lightbox.vo.AdminAiConfigResponse;
import com.natsu.lightbox.vo.AdminAiConfigTestResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Slf4j
@Service
public class AiConfigService {

    public static final long CONFIG_ID = 1L;

    /**
     * The effective config is read on every autosave (AI enabled + embedding
     * availability) and on every AI call, but changes only when an admin saves
     * it: a short TTL removes two SELECTs per save. The instance that handles
     * the update invalidates immediately; a second instance converges within
     * this window.
     */
    private static final long CONFIG_TTL_NANOS = Duration.ofSeconds(30).toNanos();

    private final AiConfigMapper aiConfigMapper;
    private final AiProperties aiProperties;
    private volatile CachedEffectiveConfig cachedConfig;

    public AiConfigService(AiConfigMapper aiConfigMapper, AiProperties aiProperties) {
        this.aiConfigMapper = aiConfigMapper;
        this.aiProperties = aiProperties;
    }

    public EffectiveAiConfig getEffectiveConfig() {
        CachedEffectiveConfig local = cachedConfig;
        long now = System.nanoTime();
        if (local != null && now - local.loadedAtNanos() < CONFIG_TTL_NANOS) {
            return local.config();
        }
        synchronized (this) {
            local = cachedConfig;
            now = System.nanoTime();
            if (local != null && now - local.loadedAtNanos() < CONFIG_TTL_NANOS) {
                return local.config();
            }
            EffectiveAiConfig config = loadEffectiveConfig();
            cachedConfig = new CachedEffectiveConfig(config, now);
            return config;
        }
    }

    private void invalidateEffectiveConfig() {
        cachedConfig = null;
    }

    private EffectiveAiConfig loadEffectiveConfig() {
        AiConfigEntity entity = aiConfigMapper.selectById(CONFIG_ID);

        boolean enabled =
                (entity != null && entity.getEnabled() != null) ? entity.getEnabled() : aiProperties.isEnabled();

        String baseUrl = (entity != null && StringUtils.hasText(entity.getBaseUrl()))
                ? entity.getBaseUrl().trim()
                : (aiProperties.getBaseUrl() != null ? aiProperties.getBaseUrl().trim() : "");

        String apiKey = (entity != null && StringUtils.hasText(entity.getApiKey()))
                ? entity.getApiKey().trim()
                : (aiProperties.getApiKey() != null ? aiProperties.getApiKey().trim() : "");

        String model = (entity != null && StringUtils.hasText(entity.getModel()))
                ? entity.getModel().trim()
                : (aiProperties.getModel() != null ? aiProperties.getModel().trim() : "");

        String embeddingModel = (entity != null && StringUtils.hasText(entity.getEmbeddingModel()))
                ? entity.getEmbeddingModel().trim()
                : (StringUtils.hasText(aiProperties.getEmbeddingModel())
                        ? aiProperties.getEmbeddingModel().trim()
                        : "text-embedding-3-small");

        String embeddingBaseUrl = (entity != null && StringUtils.hasText(entity.getEmbeddingBaseUrl()))
                ? entity.getEmbeddingBaseUrl().trim()
                : (StringUtils.hasText(aiProperties.getEmbeddingBaseUrl())
                        ? aiProperties.getEmbeddingBaseUrl().trim()
                        : null);

        String embeddingApiKey = (entity != null && StringUtils.hasText(entity.getEmbeddingApiKey()))
                ? entity.getEmbeddingApiKey().trim()
                : (StringUtils.hasText(aiProperties.getEmbeddingApiKey())
                        ? aiProperties.getEmbeddingApiKey().trim()
                        : null);

        boolean vectorSearchEnabled = (entity != null && entity.getVectorSearchEnabled() != null)
                ? entity.getVectorSearchEnabled()
                : aiProperties.isVectorSearchEnabled();

        int dailyFreeQuota = (entity != null && entity.getDailyFreeQuota() != null) ? entity.getDailyFreeQuota() : 50;

        return EffectiveAiConfig.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .model(model)
                .embeddingModel(embeddingModel)
                .embeddingBaseUrl(embeddingBaseUrl)
                .embeddingApiKey(embeddingApiKey)
                .vectorSearchEnabled(vectorSearchEnabled)
                .enabled(enabled)
                .dailyFreeQuota(dailyFreeQuota)
                .build();
    }

    public boolean isAiEnabled() {
        return getEffectiveConfig().isEnabled();
    }

    public AdminAiConfigResponse getAdminConfig() {
        AiConfigEntity entity = aiConfigMapper.selectById(CONFIG_ID);
        EffectiveAiConfig effective = getEffectiveConfig();

        String baseUrl = entity != null && entity.getBaseUrl() != null ? entity.getBaseUrl() : "";
        String apiKey = entity != null ? maskApiKey(entity.getApiKey()) : "";
        String model = entity != null && entity.getModel() != null ? entity.getModel() : "";
        String embeddingModel = entity != null && entity.getEmbeddingModel() != null
                ? entity.getEmbeddingModel()
                : effective.getEmbeddingModel();
        String embeddingBaseUrl = entity != null && entity.getEmbeddingBaseUrl() != null
                ? entity.getEmbeddingBaseUrl()
                : (effective.getEmbeddingBaseUrl() != null ? effective.getEmbeddingBaseUrl() : "");
        String embeddingApiKey = entity != null ? maskApiKey(entity.getEmbeddingApiKey()) : "";
        Boolean hasEmbeddingApiKey = entity != null && StringUtils.hasText(entity.getEmbeddingApiKey());
        Boolean vectorSearchEnabled = entity != null && entity.getVectorSearchEnabled() != null
                ? entity.getVectorSearchEnabled()
                : effective.isVectorSearchEnabled();
        Boolean enabled = entity != null && entity.getEnabled() != null ? entity.getEnabled() : effective.isEnabled();
        Integer dailyFreeQuota = entity != null && entity.getDailyFreeQuota() != null
                ? entity.getDailyFreeQuota()
                : effective.getDailyFreeQuota();
        Long updatedBy = entity != null ? entity.getUpdatedBy() : null;
        LocalDateTime updatedAt = entity != null ? entity.getUpdatedAt() : null;

        return AdminAiConfigResponse.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .model(model)
                .embeddingModel(embeddingModel)
                .embeddingBaseUrl(embeddingBaseUrl)
                .embeddingApiKey(embeddingApiKey)
                .hasEmbeddingApiKey(hasEmbeddingApiKey)
                .vectorSearchEnabled(vectorSearchEnabled)
                .enabled(enabled)
                .dailyFreeQuota(dailyFreeQuota)
                .configured(effective.isConfigured())
                .updatedBy(updatedBy)
                .updatedAt(updatedAt)
                .build();
    }

    @Transactional(rollbackFor = Exception.class)
    public AdminAiConfigResponse updateConfig(Long adminUserId, AdminAiConfigUpdateRequest request) {
        aiConfigMapper.lockById(CONFIG_ID);
        AiConfigEntity entity = aiConfigMapper.selectById(CONFIG_ID);
        if (entity == null) {
            entity = AiConfigEntity.builder()
                    .id(CONFIG_ID)
                    .baseUrl("")
                    .apiKey("")
                    .model("")
                    .embeddingModel("text-embedding-3-small")
                    .embeddingBaseUrl("")
                    .embeddingApiKey("")
                    .vectorSearchEnabled(true)
                    .enabled(true)
                    .dailyFreeQuota(50)
                    .build();
        }

        if (request.getBaseUrl() != null) {
            entity.setBaseUrl(request.getBaseUrl().trim());
        }
        if (request.getModel() != null) {
            entity.setModel(request.getModel().trim());
        }
        if (request.getEmbeddingModel() != null) {
            entity.setEmbeddingModel(request.getEmbeddingModel().trim());
        }
        if (request.getEmbeddingBaseUrl() != null) {
            entity.setEmbeddingBaseUrl(request.getEmbeddingBaseUrl().trim());
        }
        if (request.getVectorSearchEnabled() != null) {
            entity.setVectorSearchEnabled(request.getVectorSearchEnabled());
        }
        if (request.getEnabled() != null) {
            entity.setEnabled(request.getEnabled());
        }
        if (request.getDailyFreeQuota() != null) {
            entity.setDailyFreeQuota(request.getDailyFreeQuota());
        }
        if (request.getApiKey() != null) {
            String newKey = request.getApiKey().trim();
            // If masked, keep existing key
            if (!isMasked(newKey)) {
                entity.setApiKey(newKey);
            }
        }
        if (request.getEmbeddingApiKey() != null) {
            String newEmbeddingKey = request.getEmbeddingApiKey().trim();
            if (!isMasked(newEmbeddingKey)) {
                entity.setEmbeddingApiKey(newEmbeddingKey);
            }
        }

        entity.setUpdatedBy(adminUserId);
        entity.setUpdatedAt(LocalDateTime.now());

        if (aiConfigMapper.selectById(CONFIG_ID) == null) {
            aiConfigMapper.insert(entity);
        } else {
            aiConfigMapper.updateById(entity);
        }
        // The same-instance cache must not serve the pre-update row; the
        // after-completion hook also drops whatever the transaction leaves
        // cached if it rolls back.
        invalidateEffectiveConfig();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    invalidateEffectiveConfig();
                }
            });
        }

        log.info("AI configuration updated by adminUserId={}", adminUserId);
        return getAdminConfig();
    }

    public AdminAiConfigTestResponse testConnection(AdminAiConfigTestRequest request) {
        EffectiveAiConfig effective = getEffectiveConfig();

        String targetBaseUrl = request != null && request.getBaseUrl() != null
                ? request.getBaseUrl().trim()
                : (effective != null ? effective.getBaseUrl() : "");

        String targetApiKey = effective != null ? effective.getApiKey() : "";
        if (request != null && request.getApiKey() != null && !isMasked(request.getApiKey())) {
            targetApiKey = request.getApiKey().trim();
        }

        boolean isEmbeddingTest = request != null
                && ("embedding".equalsIgnoreCase(request.getTestType())
                        || (!StringUtils.hasText(request.getModel())
                                && StringUtils.hasText(request.getEmbeddingModel())));

        if (isEmbeddingTest) {
            String targetEmbeddingModel = request != null && request.getEmbeddingModel() != null
                    ? request.getEmbeddingModel().trim()
                    : (effective != null ? effective.getEmbeddingModel() : "");

            // Embedding tests fall back to the stored embedding settings before
            // the chat ones: reaching for the chat endpoint/credentials turned a
            // "test embeddings" click into a confusing 401 or a non-JSON reply
            // from the chat provider. Chat values stay as the last resort so a
            // single-provider setup still works.
            String targetEmbeddingBaseUrl = "";
            if (request != null && StringUtils.hasText(request.getEmbeddingBaseUrl())) {
                targetEmbeddingBaseUrl = request.getEmbeddingBaseUrl().trim();
            } else if (effective != null && StringUtils.hasText(effective.getEffectiveEmbeddingBaseUrl())) {
                targetEmbeddingBaseUrl = effective.getEffectiveEmbeddingBaseUrl();
            } else if (StringUtils.hasText(targetBaseUrl)) {
                targetEmbeddingBaseUrl = targetBaseUrl;
            }

            String targetEmbeddingApiKey = "";
            if (request != null
                    && StringUtils.hasText(request.getEmbeddingApiKey())
                    && !isMasked(request.getEmbeddingApiKey())) {
                targetEmbeddingApiKey = request.getEmbeddingApiKey().trim();
            } else if (effective != null && StringUtils.hasText(effective.getEffectiveEmbeddingApiKey())) {
                targetEmbeddingApiKey = effective.getEffectiveEmbeddingApiKey();
            } else if (StringUtils.hasText(targetApiKey)) {
                targetEmbeddingApiKey = targetApiKey;
            }

            if (!StringUtils.hasText(targetEmbeddingBaseUrl)
                    || !StringUtils.hasText(targetEmbeddingApiKey)
                    || !StringUtils.hasText(targetEmbeddingModel)) {
                return AdminAiConfigTestResponse.builder()
                        .success(false)
                        .model(targetEmbeddingModel)
                        .message("Embedding 基础地址 (Base URL)、API Key 或模型名称未配置完整")
                        .latencyMs(null)
                        .build();
            }

            String endpoint = OpenAiCompatibleEmbeddingClient.resolveEmbeddingEndpoint(targetEmbeddingBaseUrl);
            SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
            requestFactory.setConnectTimeout(5000);
            requestFactory.setReadTimeout(10000);

            RestClient testClient =
                    RestClient.builder().requestFactory(requestFactory).build();
            long start = System.currentTimeMillis();
            try {
                Map<String, Object> body = Map.of("model", targetEmbeddingModel, "input", "ping");

                JsonNode response = testClient
                        .post()
                        .uri(endpoint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + targetEmbeddingApiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(JsonNode.class);

                long latencyMs = System.currentTimeMillis() - start;
                Integer dimension = null;
                if (response != null
                        && response.has("data")
                        && response.get("data").isArray()
                        && !response.get("data").isEmpty()) {
                    JsonNode embeddingNode = response.get("data").get(0).get("embedding");
                    if (embeddingNode != null && embeddingNode.isArray()) {
                        dimension = embeddingNode.size();
                    }
                }

                return AdminAiConfigTestResponse.builder()
                        .success(true)
                        .model(targetEmbeddingModel)
                        .dimension(dimension)
                        .message(dimension != null ? "Embedding 连接成功 (向量维度: " + dimension + ")" : "Embedding 连接成功")
                        .latencyMs(latencyMs)
                        .build();
            } catch (Exception ex) {
                long latencyMs = System.currentTimeMillis() - start;
                String msg = ex.getMessage();
                if (msg != null && msg.length() > 200) {
                    msg = msg.substring(0, 200) + "...";
                }
                log.warn("Embedding connection test failed: {}", msg);
                return AdminAiConfigTestResponse.builder()
                        .success(false)
                        .model(targetEmbeddingModel)
                        .message("Embedding 连接失败: " + (msg != null ? msg : "未知网络或响应异常"))
                        .latencyMs(latencyMs)
                        .build();
            }
        }

        String targetModel = request != null && request.getModel() != null
                ? request.getModel().trim()
                : (effective != null ? effective.getModel() : "");

        if (!StringUtils.hasText(targetBaseUrl)
                || !StringUtils.hasText(targetApiKey)
                || !StringUtils.hasText(targetModel)) {
            return AdminAiConfigTestResponse.builder()
                    .success(false)
                    .model(targetModel)
                    .message("Base URL、API Key 或模型名称未配置完整")
                    .latencyMs(null)
                    .build();
        }

        String endpoint = resolveEndpoint(targetBaseUrl);

        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(5000);
        requestFactory.setReadTimeout(10000);

        RestClient testClient =
                RestClient.builder().requestFactory(requestFactory).build();

        long start = System.currentTimeMillis();
        try {
            Map<String, Object> body = Map.of(
                    "model",
                    targetModel,
                    "messages",
                    List.of(Map.of("role", "user", "content", "ping")),
                    "max_tokens",
                    5);

            testClient
                    .post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + targetApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            long latencyMs = System.currentTimeMillis() - start;
            return AdminAiConfigTestResponse.builder()
                    .success(true)
                    .model(targetModel)
                    .message("连接成功")
                    .latencyMs(latencyMs)
                    .build();
        } catch (Exception ex) {
            long latencyMs = System.currentTimeMillis() - start;
            String msg = ex.getMessage();
            if (msg != null && msg.length() > 200) {
                msg = msg.substring(0, 200) + "...";
            }
            log.warn("AI connection test failed: {}", msg);
            return AdminAiConfigTestResponse.builder()
                    .success(false)
                    .model(targetModel)
                    .message("连接失败: " + (msg != null ? msg : "未知网络或响应异常"))
                    .latencyMs(latencyMs)
                    .build();
        }
    }

    public static String maskApiKey(String apiKey) {
        if (!StringUtils.hasText(apiKey)) {
            return "";
        }
        String trimmed = apiKey.trim();
        if (trimmed.length() <= 8) {
            return "********";
        }
        String prefix = trimmed.substring(0, Math.min(3, trimmed.length()));
        String suffix = trimmed.substring(trimmed.length() - Math.min(4, trimmed.length()));
        return prefix + "****" + suffix;
    }

    public static boolean isMasked(String apiKey) {
        if (apiKey == null) {
            return false;
        }
        return apiKey.contains("****");
    }

    public static String resolveEndpoint(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) {
            return "/chat/completions";
        }
        String trimmed = baseUrl.trim();
        if (trimmed.endsWith("/chat/completions")) {
            return trimmed;
        }
        if (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + "/chat/completions";
    }

    private record CachedEffectiveConfig(EffectiveAiConfig config, long loadedAtNanos) {}
}
