package com.natsu.lightbox.service.ai;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.ResultCode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

public class OpenAiCompatibleClient implements AiClient {

    private final RestClient restClient;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleClient(RestClient restClient,
                                  AiProperties aiProperties,
                                  ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    @Override
    public List<String> recommendTags(String title, String contentPlain) {
        String content = chat(
            "You generate concise note tags.",
            AiPrompts.tag(title, contentPlain),
            0.2
        );
        return parseStringList(content, 5);
    }

    @Override
    public List<String> expandSearchKeywords(String question) {
        String content = chat(
            "You rewrite natural language note questions into search keywords.",
            AiPrompts.searchKeywords(question),
            0.2
        );
        return parseStringList(content, 3);
    }

    @Override
    public List<String> extractSearchTopics(String question) {
        String content = chat(
            "You identify the core knowledge topics from the user's note question.",
            AiPrompts.searchTopics(question),
            0.2
        );
        return parseStringList(content, 2);
    }

    @Override
    public String answerQuestion(String question, List<AiSearchReference> references) {
        return chat(
            "You answer questions based on note references and cite them.",
            AiPrompts.searchAnswer(question, references),
            0.3
        );
    }

    private String chat(String systemPrompt, String userPrompt, double temperature) {
        ensureConfigured();

        JsonNode response = restClient.post()
            .uri("/chat/completions")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + aiProperties.getApiKey())
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of(
                "model", aiProperties.getModel(),
                "temperature", temperature,
                "messages", List.of(
                    Map.of("role", "system", "content", systemPrompt),
                    Map.of("role", "user", "content", userPrompt)
                )
            ))
            .retrieve()
            .body(JsonNode.class);

        if (response == null) {
            return "";
        }
        return response.path("choices").path(0).path("message").path("content").asText("");
    }

    private void ensureConfigured() {
        if (!StringUtils.hasText(aiProperties.getApiKey())
            || !StringUtils.hasText(aiProperties.getBaseUrl())
            || !StringUtils.hasText(aiProperties.getModel())) {
            throw new BusinessException(ResultCode.NOT_IMPLEMENTED, "AI configuration is incomplete");
        }
    }

    List<String> parseStringList(String rawContent, int limit) {
        if (!StringUtils.hasText(rawContent)) {
            return List.of();
        }

        String content = rawContent.trim();
        try {
            List<String> values = objectMapper.readValue(content, new TypeReference<List<String>>() { });
            return normalize(values, limit);
        } catch (Exception ignored) {
        }

        String cleaned = content
            .replace("[", "")
            .replace("]", "")
            .replace("\"", "")
            .replace("\uFF0C", ",");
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

