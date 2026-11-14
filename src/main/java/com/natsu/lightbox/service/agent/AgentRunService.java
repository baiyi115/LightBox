package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.entity.AgentRunEventEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import com.natsu.lightbox.vo.AgentRunEventResponse;
import com.natsu.lightbox.vo.AgentRunResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class AgentRunService {
    private static final Logger log = LoggerFactory.getLogger(AgentRunService.class);

    public static final String STATUS_CREATED = "CREATED";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_WAITING_APPROVAL = "WAITING_APPROVAL";
    public static final String STATUS_SUCCEEDED = "SUCCEEDED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_CANCELLED = "CANCELLED";

    private final AgentRunMapper runMapper;
    private final AgentRunEventMapper runEventMapper;
    private final AgentConversationMapper conversationMapper;
    private final AgentRunEventWriter eventWriter;
    private final LightboxMetrics metrics;
    private final ConcurrentHashMap<Long, Long> runStarts = new ConcurrentHashMap<>();
    private final java.util.Set<Long> firstTokens = ConcurrentHashMap.newKeySet();

    public AgentRunService(
            AgentRunMapper runMapper,
            AgentRunEventMapper runEventMapper,
            AgentConversationMapper conversationMapper,
            AgentRunEventWriter eventWriter,
            LightboxMetrics metrics) {
        this.runMapper = runMapper;
        this.runEventMapper = runEventMapper;
        this.conversationMapper = conversationMapper;
        this.eventWriter = eventWriter;
        this.metrics = metrics;
    }

    @Transactional(rollbackFor = Exception.class)
    public AgentRunEntity createAndAcquireRun(
            Long userId, Long conversationId, String triggerType, String inputQuery, Long currentNoteId) {
        LocalDateTime now = LocalDateTime.now();
        AgentRunEntity run = new AgentRunEntity();
        run.setUserId(userId);
        run.setConversationId(conversationId);
        run.setStatus(STATUS_CREATED);
        run.setTriggerType(StringUtils.hasText(triggerType) ? triggerType : "CHAT");
        run.setInputQuery(inputQuery);
        run.setCurrentNoteId(currentNoteId);
        run.setEventsComplete(true);
        run.setLastEventSeq(0L);
        run.setStartedAt(now);
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        runMapper.insert(run);

        int acquired = conversationMapper.acquireActiveRun(conversationId, userId, run.getId());
        if (acquired == 0) {
            run.setStatus(STATUS_FAILED);
            run.setErrorMessage("This conversation is already generating a response");
            run.setFinishedAt(LocalDateTime.now());
            run.setUpdatedAt(LocalDateTime.now());
            runMapper.updateById(run);
            throw new BusinessException(ResultCode.BAD_REQUEST, "This conversation is already generating a response");
        }

        run.setStatus(STATUS_RUNNING);
        run.setUpdatedAt(LocalDateTime.now());
        runMapper.updateById(run);
        runStarts.put(run.getId(), System.nanoTime());
        metrics.recordAgentRunStarted(run.getTriggerType());
        return run;
    }

    public void releaseRunLock(Long conversationId, Long runId) {
        if (conversationId != null && runId != null) {
            conversationMapper.releaseActiveRun(conversationId, runId);
        }
    }

    /**
     * Streaming deltas are delivered once to the live SSE client and never replayed;
     * persisting one row per token would put hundreds of inserts per answer in the
     * streaming hot path. Only durable events get a seq and a DB row.
     */
    private static final java.util.Set<String> TRANSIENT_EVENT_TYPES = java.util.Set.of("answer_delta");

    public void publishEvent(Long runId, AgentEvent event, java.util.function.Consumer<AgentEvent> publisher) {
        Long start = runStarts.get(runId);
        if (start != null
                && ("answer_delta".equals(event.type()) || "answer".equals(event.type()))
                && firstTokens.add(runId))
            metrics.recordAgentTiming(java.time.Duration.ofNanos(System.nanoTime() - start), true);
        if (TRANSIENT_EVENT_TYPES.contains(event.type())) {
            publisher.accept(event.withRunSeq(runId, null));
            return;
        }
        eventWriter.publish(runId, event, publisher);
    }

    public void linkAssistant(Long runId, Long assistantMessageId) {
        if (runMapper.update(
                        null,
                        new LambdaUpdateWrapper<AgentRunEntity>()
                                .eq(AgentRunEntity::getId, runId)
                                .isNull(AgentRunEntity::getAssistantMessageId)
                                .set(AgentRunEntity::getAssistantMessageId, assistantMessageId))
                != 1) {
            throw new IllegalStateException("Cannot link assistant message to agent run");
        }
    }

    public void transitionStatus(Long runId, String status, String errorMessage) {
        if (runId == null) {
            return;
        }
        AgentRunEntity run = runMapper.selectById(runId);
        if (run == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        boolean isTerminal =
                STATUS_SUCCEEDED.equals(status) || STATUS_FAILED.equals(status) || STATUS_CANCELLED.equals(status);

        LambdaUpdateWrapper<AgentRunEntity> update = new LambdaUpdateWrapper<AgentRunEntity>()
                .eq(AgentRunEntity::getId, runId)
                .in(AgentRunEntity::getStatus, STATUS_CREATED, STATUS_RUNNING, STATUS_WAITING_APPROVAL)
                .set(AgentRunEntity::getStatus, status)
                .set(AgentRunEntity::getUpdatedAt, now);
        if (StringUtils.hasText(errorMessage)) {
            update.set(AgentRunEntity::getErrorMessage, errorMessage);
        }
        if (isTerminal) {
            update.set(AgentRunEntity::getFinishedAt, now);
        }
        if (runMapper.update(null, update) != 1) return;
        if (isTerminal || STATUS_WAITING_APPROVAL.equals(status)) {
            Long started = runStarts.remove(runId);
            firstTokens.remove(runId);
            if (started != null)
                metrics.recordAgentTiming(java.time.Duration.ofNanos(System.nanoTime() - started), false);
        }
        if (isTerminal) {
            releaseRunLock(run.getConversationId(), runId);
            if (STATUS_SUCCEEDED.equals(status)) {
                metrics.recordAgentRunSucceeded();
            } else if (STATUS_FAILED.equals(status)) {
                metrics.recordAgentRunFailed();
            } else if (STATUS_CANCELLED.equals(status)) {
                metrics.recordAgentRunCancelled();
            }
        }
    }

    public boolean isWaitingApproval(Long runId) {
        AgentRunEntity run = runMapper.selectById(runId);
        return run != null && STATUS_WAITING_APPROVAL.equals(run.getStatus());
    }

    public List<Long> waitingRunIds() {
        return runMapper
                .selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AgentRunEntity>()
                        .eq(AgentRunEntity::getStatus, STATUS_WAITING_APPROVAL)
                        .orderByAsc(AgentRunEntity::getId)
                        .last("LIMIT 500"))
                .stream()
                .map(AgentRunEntity::getId)
                .toList();
    }

    public AgentRunResponse getRun(Long userId, Long runId) {
        return AgentRunResponse.from(ownedRun(userId, runId));
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<AgentRunEventResponse> getEventsAfter(Long userId, Long runId, Long afterSeq) {
        return getEventPage(userId, runId, afterSeq, 200, null).events();
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public com.natsu.lightbox.vo.AgentRunEventPageResponse getEventPage(
            Long userId, Long runId, Long afterSeq, Integer limit, Long throughSeq) {
        long cursor = afterSeq == null ? 0 : afterSeq;
        int pageSize = limit == null ? 100 : limit;
        if (cursor < 0 || (throughSeq != null && throughSeq < 0) || pageSize < 1 || pageSize > 200) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Invalid event cursor or limit");
        }
        AgentRunEntity run = ownedRun(userId, runId);
        long committedMax = runEventMapper.selectMaxSeqByRunId(runId);
        long horizon = throughSeq == null ? committedMax : Math.min(throughSeq, committedMax);
        List<AgentRunEventEntity> rows = runEventMapper.selectList(new LambdaQueryWrapper<AgentRunEventEntity>()
                .eq(AgentRunEventEntity::getRunId, runId)
                .gt(AgentRunEventEntity::getSeq, cursor)
                .le(AgentRunEventEntity::getSeq, horizon)
                .orderByAsc(AgentRunEventEntity::getSeq)
                .last("LIMIT " + (pageSize + 1)));
        boolean more = rows.size() > pageSize;
        List<AgentRunEventResponse> page = rows.stream()
                .limit(pageSize)
                .map(row -> {
                    try {
                        var json = new com.fasterxml.jackson.databind.ObjectMapper();
                        row.setPayloadJson(json.writeValueAsString(AgentRunEventWriter.publicEvent(
                                json.readValue(row.getPayloadJson(), AgentEvent.class), json)));
                    } catch (Exception ex) {
                        row.setPayloadJson("{}");
                    }
                    return AgentRunEventResponse.from(row);
                })
                .toList();
        long next = page.isEmpty() ? cursor : page.get(page.size() - 1).getSeq();
        return new com.natsu.lightbox.vo.AgentRunEventPageResponse(
                page, next, more, horizon, Boolean.TRUE.equals(run.getEventsComplete()));
    }

    private AgentRunEntity ownedRun(Long userId, Long runId) {
        AgentRunEntity run = runMapper.selectById(runId);
        if (run == null || !userId.equals(run.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent run not found");
        }
        var conversation = conversationMapper.selectById(run.getConversationId());
        if (conversation == null || !userId.equals(conversation.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent run not found");
        }
        return run;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional(rollbackFor = Exception.class)
    public void recoverInterruptedRuns() {
        runMapper.failInterruptedAssistantMessages();
        runMapper.update(
                null,
                new LambdaUpdateWrapper<AgentRunEntity>()
                        .in(AgentRunEntity::getStatus, STATUS_CREATED, STATUS_RUNNING)
                        .set(AgentRunEntity::getStatus, STATUS_FAILED)
                        .set(AgentRunEntity::getErrorMessage, "Interrupted by server restart")
                        .set(AgentRunEntity::getFinishedAt, LocalDateTime.now())
                        .set(AgentRunEntity::getUpdatedAt, LocalDateTime.now()));
        conversationMapper.clearAllActiveRuns();
    }
}
