package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.entity.NoteEntity;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class AiKeywordService {

    private static final String KEYWORD_KEY_PREFIX = "lightbox:note:keywords:";

    private final AiClient aiClient;
    private final AiProperties aiProperties;
    private final AiConfigService aiConfigService;
    private final StringRedisTemplate redisTemplate;

    public AiKeywordService(AiClient aiClient,
                            AiProperties aiProperties,
                            StringRedisTemplate redisTemplate) {
        this(aiClient, aiProperties, null, redisTemplate);
    }

    @Autowired
    public AiKeywordService(AiClient aiClient,
                            AiProperties aiProperties,
                            AiConfigService aiConfigService,
                            StringRedisTemplate redisTemplate) {
        this.aiClient = aiClient;
        this.aiProperties = aiProperties;
        this.aiConfigService = aiConfigService;
        this.redisTemplate = redisTemplate;
    }

    public void extractKeywords(NoteEntity noteEntity) {
        if (noteEntity == null || !isAiEnabled()) {
            return;
        }
        try {
            String title = noteEntity.getTitle() != null ? noteEntity.getTitle() : "";
            String content = noteEntity.getContentPlain() != null ? noteEntity.getContentPlain() : "";
            if (title.isBlank() && content.isBlank()) {
                return;
            }
            List<String> keywords = aiClient.extractKeywords(title, content);
            if (keywords.isEmpty()) {
                return;
            }
            Set<String> allKeywords = loadExistingKeywords(noteEntity.getId());
            allKeywords.addAll(keywords);
            String key = KEYWORD_KEY_PREFIX + noteEntity.getId();
            redisTemplate.opsForValue().set(key, String.join(",", allKeywords));
            log.info("Extracted {} keywords for noteId={}", keywords.size(), noteEntity.getId());
        } catch (Exception ex) {
            log.warn("Failed to extract keywords for noteId={}", noteEntity.getId(), ex);
        }
    }

    public Set<String> loadKeywords(Long noteId) {
        return loadExistingKeywords(noteId);
    }

    private Set<String> loadExistingKeywords(Long noteId) {
        Set<String> keywords = new LinkedHashSet<>();
        try {
            String value = redisTemplate.opsForValue().get(KEYWORD_KEY_PREFIX + noteId);
            if (StringUtils.hasText(value)) {
                for (String kw : value.split(",")) {
                    if (StringUtils.hasText(kw)) {
                        keywords.add(kw.trim());
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("Failed to load keywords for noteId={}", noteId, ex);
        }
        return keywords;
    }

    private boolean isAiEnabled() {
        if (aiConfigService != null) {
            return aiConfigService.isAiEnabled();
        }
        return aiProperties.isEnabled();
    }
}
