package com.natsu.lightbox.service.ai.mq;

import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnProperty(prefix = "lightbox.mq", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "rocketmq", name = "name-server")
public class AiTagMessageProducer {

    private final RocketMQTemplate rocketMQTemplate;
    private final String topic;

    public AiTagMessageProducer(RocketMQTemplate rocketMQTemplate,
                                @Value("${lightbox.mq.ai-tag-topic}") String topic) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.topic = topic;
    }

    public void send(AiTagMessage message) {
        rocketMQTemplate.convertAndSend(topic, message);
    }

    public void sendQuietly(AiTagMessage message) {
        try {
            send(message);
        } catch (Exception ex) {
            log.warn("Failed to send ai tag message for noteId={}", message.getNoteId(), ex);
        }
    }
}

