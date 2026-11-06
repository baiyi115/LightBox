package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.service.agent.AgentMessage;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

public class OpenAiCompatibleClient implements AiClient {
    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);

    private final RestClient restClient;
    private final AiConfigService aiConfigService;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleClient(RestClient restClient, AiProperties aiProperties, ObjectMapper objectMapper) {
        this(restClient, null, aiProperties, objectMapper);
    }

    public OpenAiCompatibleClient(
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
    public List<String> recommendTags(String title, String contentPlain) {
        String content = chat("You generate concise note tags.", AiPrompts.tag(title, contentPlain), 0.2);
        return parseStringList(content, 5);
    }

    @Override
    public String summarize(String title, String contentPlain) {
        return chat(
                "You write concise, single-paragraph note summaries.", AiPrompts.summarize(title, contentPlain), 0.3);
    }

    @Override
    public String chatWithTools(List<AgentMessage> messages, List<Map<String, Object>> tools) {
        EffectiveAiConfig config = getEffectiveConfig();
        ensureConfigured(config);

        List<Map<String, Object>> apiMessages = buildApiMessages(messages);

        Map<String, Object> body = new HashMap<>();
        body.put("model", config.getModel());
        body.put("temperature", 0.3);
        body.put("messages", apiMessages);
        body.put("tools", tools);

        JsonNode response = restClient
                .post()
                .uri(resolveEndpoint(config.getBaseUrl()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class);

        return extractResponseContent(response);
    }

    @Override
    public String transformTextStream(String systemPrompt, String userMessage, Consumer<String> onChunk) {
        EffectiveAiConfig config = getEffectiveConfig();
        ensureConfigured(config);

        List<Map<String, Object>> apiMessages = new ArrayList<>();
        apiMessages.add(Map.of("role", "system", "content", systemPrompt));
        apiMessages.add(Map.of("role", "user", "content", userMessage));

        Map<String, Object> body = new HashMap<>();
        body.put("model", config.getModel());
        body.put("temperature", 0.5);
        body.put("messages", apiMessages);
        body.put("stream", true);

        boolean[] emittedAnyChunk = {false};
        try {
            return streamCompletion(config, body, onChunk, emittedAnyChunk);
        } catch (Exception e) {
            if (e instanceof java.util.concurrent.CancellationException cancellation) {
                throw cancellation;
            }
            log.error("Streaming text operation failed", e);
            if (emittedAnyChunk[0]) {
                throw new RuntimeException("Streaming text operation failed after partial output", e);
            }
            String fallback = chat(systemPrompt, userMessage, 0.5);
            if (onChunk != null && StringUtils.hasText(fallback)) {
                onChunk.accept(fallback);
            }
            return fallback;
        }
    }

    @Override
    public String chatStream(List<AgentMessage> messages, List<Map<String, Object>> tools, Consumer<String> onChunk) {
        EffectiveAiConfig config = getEffectiveConfig();
        ensureConfigured(config);

        List<Map<String, Object>> apiMessages = buildApiMessages(messages);

        Map<String, Object> body = new HashMap<>();
        body.put("model", config.getModel());
        body.put("temperature", 0.3);
        body.put("messages", apiMessages);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
        }
        body.put("stream", true);

        // Tracks whether any chunk already reached the client: after that, a
        // non-stream retry would duplicate the answer (and double the billing).
        boolean[] emittedAnyChunk = {false};
        try {
            return streamCompletion(config, body, onChunk, emittedAnyChunk);
        } catch (Exception e) {
            // Client disconnects surface as CancellationException and must abort the run.
            if (e instanceof java.util.concurrent.CancellationException cancellation) {
                throw cancellation;
            }
            log.error("Streaming chat failed", e);
            if (emittedAnyChunk[0]) {
                // The client already saw partial output; a silent full retry would
                // duplicate the answer text. Surface the failure instead.
                throw new RuntimeException("Streaming chat failed after emitting partial content", e);
            }
            String fallback = chatWithTools(messages, tools);
            if (onChunk != null
                    && StringUtils.hasText(fallback)
                    && !fallback.trim().startsWith("{")) {
                onChunk.accept(fallback);
            }
            return fallback;
        }
    }

    /**
     * Reads one OpenAI-compatible SSE response, forwarding text chunks and
     * collecting streamed tool calls. Shared by the agent loop and the
     * single-prompt text operations so both stream the same way.
     */
    private String streamCompletion(
            EffectiveAiConfig config, Map<String, Object> body, Consumer<String> onChunk, boolean[] emittedAnyChunk)
            throws Exception {
        StringBuilder content = new StringBuilder();
        Map<Integer, StreamToolCall> toolCalls = new HashMap<>();

        restClient
                .post()
                .uri(resolveEndpoint(config.getBaseUrl()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange((request, response) -> {
                    if (response.getStatusCode().isError()) {
                        throw new RuntimeException("Streaming chat failed with status " + response.getStatusCode());
                    }
                    try (BufferedReader reader =
                            new BufferedReader(new InputStreamReader(response.getBody(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (!line.startsWith("data:")) {
                                continue;
                            }
                            String data = line.substring(5).trim();
                            if (data.isEmpty() || "[DONE]".equals(data)) {
                                if ("[DONE]".equals(data)) {
                                    break;
                                }
                                continue;
                            }
                            try {
                                JsonNode node = objectMapper.readTree(data);
                                JsonNode choices = node.path("choices");
                                if (!choices.isArray() || choices.isEmpty()) {
                                    continue;
                                }
                                JsonNode delta = choices.get(0).path("delta");
                                JsonNode contentNode = delta.path("content");
                                accumulateStreamToolCalls(delta.path("tool_calls"), toolCalls);
                                if (!contentNode.isMissingNode() && !contentNode.isNull()) {
                                    String chunk = contentNode.asText("");
                                    if (!chunk.isEmpty()) {
                                        content.append(chunk);
                                        // Avoid leaking partial prose into the UI when the model is actually
                                        // emitting tool calls for the agent loop.
                                        if (onChunk != null && toolCalls.isEmpty()) {
                                            emittedAnyChunk[0] = true;
                                            onChunk.accept(chunk);
                                        }
                                    }
                                }
                            } catch (java.util.concurrent.CancellationException cancellation) {
                                throw cancellation;
                            } catch (Exception e) {
                                log.debug("Failed to parse SSE data: {}", data, e);
                            }
                        }
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        log.error("SSE stream read error", e);
                        throw new RuntimeException("SSE stream read error", e);
                    }
                    return null;
                });

        if (!toolCalls.isEmpty()) {
            return serializeStreamToolCalls(toolCalls);
        }
        return content.toString();
    }

    private void accumulateStreamToolCalls(JsonNode toolCallsNode, Map<Integer, StreamToolCall> toolCalls) {
        if (toolCallsNode == null || !toolCallsNode.isArray()) {
            return;
        }
        for (JsonNode toolCallNode : toolCallsNode) {
            int index = toolCallNode.path("index").asInt(toolCalls.size());
            StreamToolCall toolCall = toolCalls.computeIfAbsent(index, ignored -> new StreamToolCall());
            if (toolCallNode.hasNonNull("id")) {
                toolCall.id = toolCallNode.get("id").asText();
            }
            if (toolCallNode.hasNonNull("type")) {
                toolCall.type = toolCallNode.get("type").asText();
            }
            JsonNode functionNode = toolCallNode.path("function");
            if (functionNode.hasNonNull("name")) {
                toolCall.name = functionNode.get("name").asText();
            }
            if (functionNode.has("arguments") && !functionNode.get("arguments").isNull()) {
                toolCall.arguments.append(functionNode.get("arguments").asText(""));
            }
        }
    }

    private String serializeStreamToolCalls(Map<Integer, StreamToolCall> toolCalls) {
        try {
            List<Map<String, Object>> serialized = toolCalls.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(entry -> {
                        StreamToolCall toolCall = entry.getValue();
                        Map<String, Object> item = new HashMap<>();
                        item.put("id", StringUtils.hasText(toolCall.id) ? toolCall.id : "call-" + entry.getKey());
                        item.put("type", StringUtils.hasText(toolCall.type) ? toolCall.type : "function");
                        item.put(
                                "function",
                                Map.of(
                                        "name",
                                        toolCall.name != null ? toolCall.name : "",
                                        "arguments",
                                        toolCall.arguments.toString()));
                        return item;
                    })
                    .collect(Collectors.toList());
            return objectMapper.writeValueAsString(Map.of("tool_calls", serialized));
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize streamed tool calls", e);
        }
    }

    private static final class StreamToolCall {
        private String id;
        private String type;
        private String name;
        private final StringBuilder arguments = new StringBuilder();
    }

    private List<Map<String, Object>> buildApiMessages(List<AgentMessage> messages) {
        List<Map<String, Object>> apiMessages = new ArrayList<>();
        for (AgentMessage msg : messages) {
            Map<String, Object> m = new HashMap<>();
            m.put("role", msg.getRole());
            if (msg.getContent() != null) {
                m.put("content", msg.getContent());
            }
            if (msg.hasToolCalls()) {
                List<Map<String, Object>> toolCallsList = new ArrayList<>();
                for (var tc : msg.getToolCalls()) {
                    Map<String, Object> funcMap = new HashMap<>();
                    funcMap.put("id", tc.id() != null ? tc.id() : "");
                    funcMap.put("type", "function");
                    funcMap.put(
                            "function",
                            Map.of("name", tc.name(), "arguments", tc.arguments() != null ? tc.arguments() : "{}"));
                    toolCallsList.add(funcMap);
                }
                m.put("tool_calls", toolCallsList);
            }
            if (msg.getToolCallId() != null) {
                m.put("tool_call_id", msg.getToolCallId());
                m.put("name", msg.getToolCallName());
            }
            apiMessages.add(m);
        }
        return apiMessages;
    }

    private String extractResponseContent(JsonNode response) {
        if (response == null) {
            return "";
        }

        JsonNode choice = response.path("choices").path(0);
        JsonNode message = choice.path("message");

        JsonNode toolCallsNode = message.path("tool_calls");
        if (toolCallsNode.isArray() && toolCallsNode.size() > 0) {
            try {
                return objectMapper.writeValueAsString(Map.of("tool_calls", toolCallsNode));
            } catch (Exception e) {
                log.warn("Failed to serialize tool calls", e);
                return message.path("content").asText("");
            }
        }

        return message.path("content").asText("");
    }

    private String chat(String systemPrompt, String userPrompt, double temperature) {
        EffectiveAiConfig config = getEffectiveConfig();
        ensureConfigured(config);

        JsonNode response = restClient
                .post()
                .uri(resolveEndpoint(config.getBaseUrl()))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + config.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "model", config.getModel(),
                        "temperature", temperature,
                        "messages",
                                List.of(
                                        Map.of("role", "system", "content", systemPrompt),
                                        Map.of("role", "user", "content", userPrompt))))
                .retrieve()
                .body(JsonNode.class);

        if (response == null) {
            return "";
        }
        return response.path("choices").path(0).path("message").path("content").asText("");
    }

    private EffectiveAiConfig getEffectiveConfig() {
        if (aiConfigService != null) {
            return aiConfigService.getEffectiveConfig();
        }
        return EffectiveAiConfig.builder()
                .baseUrl(aiProperties.getBaseUrl())
                .apiKey(aiProperties.getApiKey())
                .model(aiProperties.getModel())
                .enabled(aiProperties.isEnabled())
                .dailyFreeQuota(50)
                .build();
    }

    private void ensureConfigured(EffectiveAiConfig config) {
        if (!config.isConfigured()) {
            throw new BusinessException(ResultCode.NOT_IMPLEMENTED, "AI configuration is incomplete");
        }
        if (!config.isEnabled()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "AI service is currently disabled");
        }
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

    List<String> parseStringList(String rawContent, int limit) {
        if (!StringUtils.hasText(rawContent)) {
            return List.of();
        }

        String content = rawContent.trim();
        try {
            List<String> values = objectMapper.readValue(content, new TypeReference<List<String>>() {});
            return normalize(values, limit);
        } catch (Exception ignored) {
        }

        String cleaned =
                content.replace("[", "").replace("]", "").replace("\"", "").replace("\uFF0C", ",");
        String[] parts = cleaned.split("[,\\n]");
        List<String> values = new ArrayList<>();
        for (String part : parts) {
            if (StringUtils.hasText(part)) {
                values.add(part.trim());
            }
        }
        return normalize(values, limit);
    }

    private List<String> normalize(List<String> tags, int limit) {
        Set<String> unique = new LinkedHashSet<>();
        for (String tag : tags) {
            if (!StringUtils.hasText(tag)) {
                continue;
            }
            unique.add(tag.trim());
            if (unique.size() >= limit) {
                break;
            }
        }
        return new ArrayList<>(unique);
    }
}
