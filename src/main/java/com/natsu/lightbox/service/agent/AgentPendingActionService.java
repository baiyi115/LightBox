package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class AgentPendingActionService {

    private static final Logger log = LoggerFactory.getLogger(AgentPendingActionService.class);
    public static final Duration ACTION_TTL = Duration.ofMinutes(10);
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_CLAIMED = "CLAIMED";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";
    public static final String STATUS_EXPIRED = "EXPIRED";

    private static final DefaultRedisScript<String> CLAIM_ACTION_SCRIPT = new DefaultRedisScript<>("""
        local value = redis.call('GET', KEYS[1])
        if value then
            redis.call('DEL', KEYS[1])
        end
        return value
        """, String.class);

    private final AgentPendingActionMapper pendingActionMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AgentConversationService conversationService;
    private final AgentRunService agentRunService;

    public AgentPendingActionService(AgentPendingActionMapper pendingActionMapper,
                                     StringRedisTemplate redisTemplate,
                                     ObjectMapper objectMapper,
                                     AgentConversationService conversationService,
                                     AgentRunService agentRunService) {
        this.pendingActionMapper = pendingActionMapper;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.conversationService = conversationService;
        this.agentRunService = agentRunService;
    }

    public void save(AgentPendingAction action) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = action.getExpiresAt() != null
            ? LocalDateTime.ofInstant(Instant.ofEpochMilli(action.getExpiresAt()), ZoneId.systemDefault())
            : now.plus(ACTION_TTL);

        AgentPendingActionEntity entity = new AgentPendingActionEntity();
        entity.setActionId(action.getActionId());
        entity.setUserId(action.getUserId());
        entity.setConversationId(action.getConversationId());
        entity.setRunId(action.getRunId());
        entity.setAssistantMessageId(action.getAssistantMessageId());
        entity.setToolCallId(action.getToolCallId());
        entity.setActionType(action.getType());
        entity.setPayloadJson(objectMapper.writeValueAsString(action));
        entity.setStatus(STATUS_PENDING);
        entity.setExpiresAt(expiresAt);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        pendingActionMapper.insert(entity);

        if (redisTemplate != null) {
            try {
                redisTemplate.opsForValue().set(
                    actionKey(action.getUserId(), action.getActionId()),
                    objectMapper.writeValueAsString(action),
                    ACTION_TTL);
            } catch (Exception ex) {
                log.warn("Failed to cache pending action in Redis {}", action.getActionId(), ex);
            }
        }
    }

    public AgentPendingAction claim(Long userId, String actionId) {
        String json = null;
        if (redisTemplate != null) {
            try {
                json = redisTemplate.execute(
                    CLAIM_ACTION_SCRIPT,
                    List.of(actionKey(userId, actionId)));
            } catch (Exception ex) {
                log.warn("Failed to claim agent action from Redis {}", actionId, ex);
            }
        }

        if (StringUtils.hasText(json)) {
            try {
                AgentPendingAction action = objectMapper.readValue(json, AgentPendingAction.class);
                pendingActionMapper.update(null, new LambdaUpdateWrapper<AgentPendingActionEntity>()
                    .eq(AgentPendingActionEntity::getActionId, actionId)
                    .eq(AgentPendingActionEntity::getUserId, userId)
                    .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                    .set(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                    .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));
                return action;
            } catch (Exception ex) {
                log.warn("Failed to deserialize claimed action from Redis {}", actionId, ex);
            }
        }

        // Fallback to database if Redis has expired or was not available
        AgentPendingActionEntity entity = pendingActionMapper.selectOne(
            new LambdaQueryWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getActionId, actionId)
                .eq(AgentPendingActionEntity::getUserId, userId)
                .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                .gt(AgentPendingActionEntity::getExpiresAt, LocalDateTime.now()));
        if (entity != null) {
            int updated = pendingActionMapper.update(null, new LambdaUpdateWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getId, entity.getId())
                .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                .set(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));
            if (updated > 0) {
                try {
                    return objectMapper.readValue(entity.getPayloadJson(), AgentPendingAction.class);
                } catch (Exception ex) {
                    log.error("Failed to parse pending action payload from DB {}", actionId, ex);
                }
            }
        }
        return null;
    }

    public void restore(AgentPendingAction action) {
        try {
            pendingActionMapper.update(null, new LambdaUpdateWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getActionId, action.getActionId())
                .set(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));
            if (redisTemplate != null) {
                redisTemplate.opsForValue().set(
                    actionKey(action.getUserId(), action.getActionId()),
                    objectMapper.writeValueAsString(action),
                    ACTION_TTL);
            }
        } catch (Exception restoreError) {
            log.error("Failed to restore agent action {} after execution failure", action.getActionId(), restoreError);
        }
    }

    public void resolvePersisted(Long userId, AgentPendingAction action, String status) {
        String dbStatus = "approved".equalsIgnoreCase(status) ? STATUS_APPROVED : STATUS_REJECTED;
        pendingActionMapper.update(null, new LambdaUpdateWrapper<AgentPendingActionEntity>()
            .eq(AgentPendingActionEntity::getActionId, action.getActionId())
            .eq(AgentPendingActionEntity::getUserId, userId)
            .set(AgentPendingActionEntity::getStatus, dbStatus)
            .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));

        if (action.getConversationId() != null && action.getAssistantMessageId() != null) {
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

        if (action.getRunId() != null && agentRunService != null) {
            String runFinalStatus = STATUS_APPROVED.equals(dbStatus)
                ? AgentRunService.STATUS_SUCCEEDED
                : AgentRunService.STATUS_CANCELLED;
            agentRunService.transitionStatus(action.getRunId(), runFinalStatus, null);
        }
    }

    @Scheduled(fixedDelay = 60000)
    public void expirePendingActions() {
        pendingActionMapper.update(null, new LambdaUpdateWrapper<AgentPendingActionEntity>()
            .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
            .le(AgentPendingActionEntity::getExpiresAt, LocalDateTime.now())
            .set(AgentPendingActionEntity::getStatus, STATUS_EXPIRED)
            .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));
    }

    public static String actionKey(Long userId, String actionId) {
        return "agent:action:" + userId + ":" + actionId;
    }
}
