package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class AgentPendingActionStore {

    private static final Logger log = LoggerFactory.getLogger(AgentPendingActionStore.class);
    public static final Duration ACTION_TTL = Duration.ofMinutes(10);

    private static final DefaultRedisScript<String> CLAIM_ACTION_SCRIPT = new DefaultRedisScript<>("""
        local value = redis.call('GET', KEYS[1])
        if value then
            redis.call('DEL', KEYS[1])
        end
        return value
        """, String.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AgentConversationService conversationService;
    private AgentPendingActionService pendingActionService;

    public AgentPendingActionStore(StringRedisTemplate redisTemplate,
                                   ObjectMapper objectMapper,
                                   AgentConversationService conversationService) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.conversationService = conversationService;
    }

    @Autowired(required = false)
    public void setPendingActionService(AgentPendingActionService pendingActionService) {
        this.pendingActionService = pendingActionService;
    }

    public void save(AgentPendingAction action) throws Exception {
        if (pendingActionService != null) {
            pendingActionService.save(action);
            return;
        }
        redisTemplate.opsForValue().set(
            actionKey(action.getUserId(), action.getActionId()),
            objectMapper.writeValueAsString(action),
            ACTION_TTL);
    }

    public com.natsu.lightbox.vo.AgentActionApproveResponse approvedResult(Long userId, String actionId) {
        return pendingActionService == null ? null : pendingActionService.approvedResult(userId, actionId);
    }

    public void reconcileRun(Long runId) {
        if (pendingActionService != null) pendingActionService.reconcileRun(runId);
    }

    public AgentPendingAction claim(Long userId, String actionId) {
        if (pendingActionService != null) {
            return pendingActionService.claim(userId, actionId);
        }
        try {
            String json = redisTemplate.execute(
                CLAIM_ACTION_SCRIPT,
                List.of(actionKey(userId, actionId)));
            if (StringUtils.hasText(json)) {
                return objectMapper.readValue(json, AgentPendingAction.class);
            }
        } catch (Exception ex) {
            log.warn("Failed to claim agent action {}", actionId, ex);
        }
        return null;
    }

    public void restore(AgentPendingAction action) {
        if (pendingActionService != null) {
            pendingActionService.restore(action);
            return;
        }
        try {
            save(action);
        } catch (Exception restoreError) {
            log.error("Failed to restore agent action {} after execution failure", action.getActionId(), restoreError);
        }
    }

    public void resolvePersisted(Long userId, AgentPendingAction action, String status) {
        if (pendingActionService != null) {
            pendingActionService.resolvePersisted(userId, action, status);
            return;
        }
        if (action.getConversationId() == null || action.getAssistantMessageId() == null) {
            return;
        }
        try {
            conversationService.resolveAction(
                userId,
                action.getConversationId(),
                action.getAssistantMessageId(),
                action.getActionId(),
                status);
        } catch (Exception ex) {
            log.warn("Failed to update persisted agent action {}", action.getActionId(), ex);
        }
    }

    public static String actionKey(Long userId, String actionId) {
        return "agent:action:" + userId + ":" + actionId;
    }
}
