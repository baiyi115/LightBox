package com.natsu.lightbox.service.ai.mq;

import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.TagService;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "lightbox.mq", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "rocketmq", name = "name-server")
@RocketMQMessageListener(
    topic = "${lightbox.mq.ai-tag-topic}",
    consumerGroup = "${lightbox.mq.ai-tag-consumer-group}"
)
public class AiTagMessageConsumer implements RocketMQListener<AiTagMessage> {

    private final AiClient aiClient;
    private final TagService tagService;
    private final AiProperties aiProperties;

    public AiTagMessageConsumer(AiClient aiClient,
                                TagService tagService,
                                AiProperties aiProperties) {
        this.aiClient = aiClient;
        this.tagService = tagService;
        this.aiProperties = aiProperties;
    }

    @Override
    public void onMessage(AiTagMessage message) {
        if (!aiProperties.isEnabled() || !aiProperties.isAutoApplyTagsEnabled()) {
            log.info("AI tag consumer disabled, skip noteId={}", message.getNoteId());
            return;
        }
        List<String> tags = aiClient.recommendTags(message.getTitle(), message.getContentPlain());
        if (tags.isEmpty()) {
            log.info("AI returned empty tags for noteId={}", message.getNoteId());
            return;
        }
        tagService.applyRecommendedTags(message.getNoteId(), message.getUserId(), tags);
    }
}

