package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.DemoConfigUpdateRequest;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.vo.DemoConfigResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoConfigService {

    private static final long CONFIG_ID = 1L;
    private static final TypeReference<List<String>> PROMPTS_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Boolean>> CAPABILITIES_TYPE = new TypeReference<>() {};

    private final DemoConfigMapper demoConfigMapper;
    private final ObjectMapper objectMapper;

    public DemoConfigService(DemoConfigMapper demoConfigMapper, ObjectMapper objectMapper) {
        this.demoConfigMapper = demoConfigMapper;
        this.objectMapper = objectMapper;
    }

    public DemoConfigResponse getConfig() {
        return toResponse(requireConfig());
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoConfigResponse update(DemoConfigUpdateRequest request, Long actorUserId) {
        DemoConfigEntity config = requireConfig();
        config.setEnabled(request.enabled());
        config.setTitle(request.title().trim());
        config.setNotice(request.notice().trim());
        config.setDefaultNoteKey(trimToNull(request.defaultNoteKey()));
        config.setSuggestedPromptsJson(writeJson(request.suggestedPrompts()));
        config.setCapabilitiesJson(writeJson(request.capabilities()));
        config.setSessionTtlMinutes(request.sessionTtlMinutes());
        config.setMaxActiveSessions(request.maxActiveSessions());
        config.setSessionAiQuota(request.sessionAiQuota());
        config.setDailyAiQuota(request.dailyAiQuota());
        config.setUpdatedBy(actorUserId);
        config.setUpdatedAt(LocalDateTime.now());
        demoConfigMapper.updateById(config);
        return toResponse(config);
    }

    private DemoConfigEntity requireConfig() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        return config;
    }

    private DemoConfigResponse toResponse(DemoConfigEntity config) {
        boolean enabled = Boolean.TRUE.equals(config.getEnabled());
        return new DemoConfigResponse(
                enabled,
                enabled && config.getPublishedReleaseId() != null,
                config.getTemplateUserId(),
                config.getPublishedReleaseId(),
                config.getTitle(),
                config.getNotice(),
                config.getDefaultNoteKey(),
                readJson(config.getSuggestedPromptsJson(), PROMPTS_TYPE, List.of()),
                readJson(config.getCapabilitiesJson(), CAPABILITIES_TYPE, Map.of()),
                config.getSessionTtlMinutes(),
                config.getMaxActiveSessions(),
                config.getSessionAiQuota(),
                config.getDailyAiQuota(),
                config.getUpdatedAt());
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize Demo configuration", ex);
        }
    }

    private <T> T readJson(String json, TypeReference<T> type, T defaultValue) {
        if (json == null || json.isBlank()) {
            return defaultValue;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid Demo configuration JSON", ex);
        }
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
