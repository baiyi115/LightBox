package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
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

    private static final DefaultRedisScript<String> CLAIM_ACTION_SCRIPT = new DefaultRedisScript<>(
            """
        local value = redis.call('GET', KEYS[1])
        if value then
            redis.call('DEL', KEYS[1])
        end
        return value
        """,
            String.class);

    private final AgentPendingActionMapper pendingActionMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AgentConversationService conversationService;
    private final AgentRunService agentRunService;

    public AgentPendingActionService(
            AgentPendingActionMapper pendingActionMapper,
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

    public com.natsu.lightbox.vo.AgentActionApproveResponse approvedResult(Long userId, String actionId) {
        AgentPendingActionEntity entity = pendingActionMapper.lockAction(userId, actionId);
        if (entity == null || !STATUS_APPROVED.equals(entity.getStatus())) return null;
        AgentPendingAction action = parseAction(entity.getPayloadJson(), userId, actionId);
        if (action == null || action.getResultNoteId() == null) {
            throw new IllegalStateException("Approved action result is missing");
        }
        return com.natsu.lightbox.vo.AgentActionApproveResponse.builder()
                .actionId(actionId)
                .type(action.getType())
                .noteId(action.getResultNoteId())
                .build();
    }

    public void save(AgentPendingAction action) throws Exception {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = action.getExpiresAt() != null
                ? LocalDateTime.ofInstant(Instant.ofEpochMilli(action.getExpiresAt()), ZoneId.systemDefault())
                : now.plus(ACTION_TTL);

        // Persist and cache the same deadline, including actions without an explicit TTL.
        action.setExpiresAt(expiresAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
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

        try {
            redisTemplate
                    .opsForValue()
                    .set(
                            actionKey(action.getUserId(), action.getActionId()),
                            objectMapper.writeValueAsString(action),
                            ACTION_TTL);
        } catch (Exception ex) {
            log.warn("Failed to cache pending action in Redis {}", action.getActionId(), ex);
        }
    }

    public AgentPendingAction claim(Long userId, String actionId) {
        String json = null;
        try {
            json = redisTemplate.execute(CLAIM_ACTION_SCRIPT, List.of(actionKey(userId, actionId)));
        } catch (Exception ex) {
            log.warn("Failed to claim agent action from Redis {}", actionId, ex);
        }

        if (StringUtils.hasText(json)) {
            AgentPendingAction action = parseAction(json, userId, actionId);
            if (action != null) {
                // GET-and-delete only arbitrates Redis readers. Database fallback
                // readers must compete for the same unexpired PENDING row.
                return markClaimed(userId, actionId) ? action : null;
            }
        }

        AgentPendingActionEntity entity =
                pendingActionMapper.selectOne(new LambdaQueryWrapper<AgentPendingActionEntity>()
                        .eq(AgentPendingActionEntity::getActionId, actionId)
                        .eq(AgentPendingActionEntity::getUserId, userId)
                        .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                        .gt(AgentPendingActionEntity::getExpiresAt, LocalDateTime.now()));
        if (entity == null) {
            return null;
        }
        // Parse before claiming, so a corrupt payload does not strand a CLAIMED row.
        AgentPendingAction action = parseAction(entity.getPayloadJson(), userId, actionId);
        return action != null && markClaimed(userId, actionId) ? action : null;
    }

    private AgentPendingAction parseAction(String json, Long userId, String actionId) {
        try {
            AgentPendingAction action = objectMapper.readValue(json, AgentPendingAction.class);
            if (action != null
                    && Objects.equals(userId, action.getUserId())
                    && Objects.equals(actionId, action.getActionId())) {
                return action;
            }
            log.warn("Pending action payload identity mismatch for action {}", actionId);
        } catch (Exception ex) {
            log.warn("Failed to deserialize pending action {}", actionId, ex);
        }
        return null;
    }

    private boolean markClaimed(Long userId, String actionId) {
        LocalDateTime now = LocalDateTime.now();
        return pendingActionMapper.update(
                        null,
                        new LambdaUpdateWrapper<AgentPendingActionEntity>()
                                .eq(AgentPendingActionEntity::getActionId, actionId)
                                .eq(AgentPendingActionEntity::getUserId, userId)
                                .eq(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                                .gt(AgentPendingActionEntity::getExpiresAt, now)
                                .set(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                                .set(AgentPendingActionEntity::getUpdatedAt, now))
                == 1;
    }

    public void restore(AgentPendingAction action) {
        try {
            LocalDateTime now = LocalDateTime.now();
            int updated = pendingActionMapper.update(
                    null,
                    new LambdaUpdateWrapper<AgentPendingActionEntity>()
                            .eq(AgentPendingActionEntity::getActionId, action.getActionId())
                            .eq(AgentPendingActionEntity::getUserId, action.getUserId())
                            .eq(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                            .gt(AgentPendingActionEntity::getExpiresAt, now)
                            .set(AgentPendingActionEntity::getStatus, STATUS_PENDING)
                            .set(AgentPendingActionEntity::getUpdatedAt, now));
            if (updated != 1) {
                return;
            }
            Duration remaining = action.getExpiresAt() != null
                    ? Duration.between(Instant.now(), Instant.ofEpochMilli(action.getExpiresAt()))
                    : ACTION_TTL;
            if (!remaining.isNegative() && !remaining.isZero()) {
                redisTemplate
                        .opsForValue()
                        .set(
                                actionKey(action.getUserId(), action.getActionId()),
                                objectMapper.writeValueAsString(action),
                                remaining.compareTo(ACTION_TTL) < 0 ? remaining : ACTION_TTL);
            }
        } catch (Exception restoreError) {
            log.error("Failed to restore agent action {} after execution failure", action.getActionId(), restoreError);
        }
    }

    public void resolvePersisted(Long userId, AgentPendingAction action, String status) {
        String dbStatus = "approved".equalsIgnoreCase(status) ? STATUS_APPROVED : STATUS_REJECTED;
        String payload;
        try {
            payload = objectMapper.writeValueAsString(action);
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot persist action result", ex);
        }
        int updated = pendingActionMapper.update(
                null,
                new LambdaUpdateWrapper<AgentPendingActionEntity>()
                        .set(AgentPendingActionEntity::getPayloadJson, payload)
                        .eq(AgentPendingActionEntity::getActionId, action.getActionId())
                        .eq(AgentPendingActionEntity::getUserId, userId)
                        .eq(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                        .set(AgentPendingActionEntity::getStatus, dbStatus)
                        .set(AgentPendingActionEntity::getUpdatedAt, LocalDateTime.now()));
        if (updated != 1) {
            throw new BusinessException(ResultCode.CONFLICT, "Action changed during approval");
        }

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

        reconcileRun(action.getRunId());
    }

    public void reconcileRun(Long runId) {
        if (runId == null || !agentRunService.isWaitingApproval(runId)) return;
        Long unresolved = pendingActionMapper.selectCount(new LambdaQueryWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getRunId, runId)
                .in(AgentPendingActionEntity::getStatus, STATUS_PENDING, STATUS_CLAIMED));
        if (unresolved != null && unresolved > 0) return;
        Long unsuccessful = pendingActionMapper.selectCount(new LambdaQueryWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getRunId, runId)
                .ne(AgentPendingActionEntity::getStatus, STATUS_APPROVED));
        agentRunService.transitionStatus(
                runId,
                unsuccessful != null && unsuccessful > 0
                        ? AgentRunService.STATUS_CANCELLED
                        : AgentRunService.STATUS_SUCCEEDED,
                null);
    }

    @Scheduled(fixedDelay = 60000)
    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void expirePendingActions() {
        LocalDateTime now = LocalDateTime.now();
        // Current approval calls claim and resolve in one transaction. Recover legacy claims.
        pendingActionMapper.update(
                null,
                new LambdaUpdateWrapper<AgentPendingActionEntity>()
                        .eq(AgentPendingActionEntity::getStatus, STATUS_CLAIMED)
                        .lt(AgentPendingActionEntity::getUpdatedAt, now.minusMinutes(5))
                        .gt(AgentPendingActionEntity::getExpiresAt, now)
                        .set(AgentPendingActionEntity::getStatus, STATUS_PENDING));
        List<AgentPendingActionEntity> expired =
                pendingActionMapper.selectList(new LambdaQueryWrapper<AgentPendingActionEntity>()
                        .in(AgentPendingActionEntity::getStatus, STATUS_PENDING, STATUS_CLAIMED)
                        .le(AgentPendingActionEntity::getExpiresAt, now)
                        .last("LIMIT 500"));
        if (expired == null) expired = List.of();
        for (AgentPendingActionEntity action : expired) {
            int changed = pendingActionMapper.update(
                    null,
                    new LambdaUpdateWrapper<AgentPendingActionEntity>()
                            .eq(AgentPendingActionEntity::getId, action.getId())
                            .in(AgentPendingActionEntity::getStatus, STATUS_PENDING, STATUS_CLAIMED)
                            .set(AgentPendingActionEntity::getStatus, STATUS_EXPIRED)
                            .set(AgentPendingActionEntity::getUpdatedAt, now));
            if (changed == 1) reconcileRun(action.getRunId());
        }
        // A user can approve while generation is still streaming, or two approvals
        // can commit together. A fresh sweep closes either race after commits.
        for (Long runId : agentRunService.waitingRunIds()) reconcileRun(runId);
    }

    public static String actionKey(Long userId, String actionId) {
        return "agent:action:" + userId + ":" + actionId;
    }
}
