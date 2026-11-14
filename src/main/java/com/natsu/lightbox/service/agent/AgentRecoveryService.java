package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import com.natsu.lightbox.vo.AgentRecoveryResponse;
import com.natsu.lightbox.vo.AgentRunResponse;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Read-only reconciliation snapshot. Never claims, expires, or executes an action. */
@Service
public class AgentRecoveryService {
    private final AgentConversationMapper conversations;
    private final AgentRunMapper runs;
    private final AgentRunEventMapper events;
    private final AgentPendingActionMapper actions;
    private final ObjectMapper objectMapper;

    public AgentRecoveryService(
            AgentConversationMapper conversations,
            AgentRunMapper runs,
            AgentRunEventMapper events,
            AgentPendingActionMapper actions,
            ObjectMapper objectMapper) {
        this.conversations = conversations;
        this.runs = runs;
        this.events = events;
        this.actions = actions;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AgentRecoveryResponse getRecovery(Long userId, Long conversationId) {
        var conversation = conversations.selectById(conversationId);
        if (conversation == null || !Objects.equals(userId, conversation.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Conversation not found");
        }
        AgentRunEntity run = runs.selectOne(new LambdaQueryWrapper<AgentRunEntity>()
                .eq(AgentRunEntity::getConversationId, conversationId)
                .eq(AgentRunEntity::getUserId, userId)
                .orderByDesc(AgentRunEntity::getId)
                .last("LIMIT 1"));
        if (run == null) return new AgentRecoveryResponse(null, 0, false, List.of());
        long watermark = events.selectMaxSeqByRunId(run.getId());
        List<AgentActionRequestResponse> pending = new ArrayList<>();
        List<AgentPendingActionEntity> rows = actions.selectList(new LambdaQueryWrapper<AgentPendingActionEntity>()
                .eq(AgentPendingActionEntity::getUserId, userId)
                .eq(AgentPendingActionEntity::getConversationId, conversationId)
                .eq(AgentPendingActionEntity::getRunId, run.getId())
                .eq(AgentPendingActionEntity::getStatus, AgentPendingActionService.STATUS_PENDING)
                .gt(AgentPendingActionEntity::getExpiresAt, LocalDateTime.now())
                .orderByAsc(AgentPendingActionEntity::getId));
        for (AgentPendingActionEntity row : rows) {
            AgentPendingAction action;
            try {
                action = objectMapper.readValue(row.getPayloadJson(), AgentPendingAction.class);
            } catch (Exception ex) {
                throw new IllegalStateException("Cannot read persisted pending action", ex);
            }
            // The relational identity and deadline are authoritative, not stale JSON.
            if (action == null
                    || !Objects.equals(action.getUserId(), userId)
                    || !Objects.equals(action.getActionId(), row.getActionId())
                    || !Objects.equals(action.getRunId(), run.getId())
                    || !Objects.equals(action.getConversationId(), conversationId)) {
                throw new IllegalStateException("Persisted pending action identity mismatch");
            }
            action.setExpiresAt(row.getExpiresAt()
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli());
            pending.add(AgentActionRequestResponse.from(action));
        }
        return new AgentRecoveryResponse(
                AgentRunResponse.from(run),
                watermark,
                Boolean.TRUE.equals(run.getEventsComplete()),
                List.copyOf(pending));
    }
}
