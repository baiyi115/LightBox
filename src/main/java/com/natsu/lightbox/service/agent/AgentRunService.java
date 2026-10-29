package com.natsu.lightbox.service.agent;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final ObjectMapper objectMapper;
    private final LightboxMetrics metrics;
    private final ConcurrentHashMap<Long, Long> runStarts = new ConcurrentHashMap<>();
    private final java.util.Set<Long> firstTokens = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Long, AtomicLong> runSequences = new ConcurrentHashMap<>();

    @Autowired
    public AgentRunService(AgentRunMapper runMapper,
                           AgentRunEventMapper runEventMapper,
                           AgentConversationMapper conversationMapper,
                           ObjectMapper objectMapper,
                           @Autowired(required = false) LightboxMetrics metrics) {
        this.runMapper = runMapper;
        this.runEventMapper = runEventMapper;
        this.conversationMapper = conversationMapper;
        this.objectMapper = objectMapper;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
    }

    public AgentRunService(AgentRunMapper runMapper,
                           AgentRunEventMapper runEventMapper,
                           AgentConversationMapper conversationMapper,
                           ObjectMapper objectMapper) {
        this(runMapper, runEventMapper, conversationMapper, objectMapper, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public AgentRunEntity createAndAcquireRun(Long userId,
                                              Long conversationId,
                                              String triggerType,
                                              String inputQuery,
                                              Long currentNoteId) {
        LocalDateTime now = LocalDateTime.now();
        AgentRunEntity run = new AgentRunEntity();
        run.setUserId(userId);
        run.setConversationId(conversationId);
        run.setStatus(STATUS_CREATED);
        run.setTriggerType(StringUtils.hasText(triggerType) ? triggerType : "CHAT");
        run.setInputQuery(inputQuery);
        run.setCurrentNoteId(currentNoteId);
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

    public AgentEvent recordEvent(Long runId, AgentEvent event) {
        Long start = runStarts.get(runId);
        if (start != null && ("answer_delta".equals(event.type()) || "answer".equals(event.type())) && firstTokens.add(runId))
            metrics.recordAgentTiming(java.time.Duration.ofNanos(System.nanoTime() - start), true);
        if (TRANSIENT_EVENT_TYPES.contains(event.type())) {
            return event;
        }
        long seq = runSequences.computeIfAbsent(runId, id -> new AtomicLong(runEventMapper.selectMaxSeqByRunId(id)))
            .incrementAndGet();
        AgentEvent eventWithSeq = event.withRunSeq(runId, seq);
        try {
            AgentRunEventEntity entity = new AgentRunEventEntity();
            entity.setRunId(runId);
            entity.setSeq(seq);
            entity.setEventType(event.type());
            entity.setPayloadJson(objectMapper.writeValueAsString(eventWithSeq));
            entity.setCreatedAt(LocalDateTime.now());
            runEventMapper.insert(entity);
        } catch (Exception ex) {
            log.warn("Failed to persist agent run event runId={} seq={}", runId, seq, ex);
        }
        return eventWithSeq;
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
        boolean isTerminal = STATUS_SUCCEEDED.equals(status)
            || STATUS_FAILED.equals(status)
            || STATUS_CANCELLED.equals(status);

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
            if (started != null) metrics.recordAgentTiming(java.time.Duration.ofNanos(System.nanoTime() - started), false);
        }
        if (isTerminal) {
            releaseRunLock(run.getConversationId(), runId);
            runSequences.remove(runId);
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
        return runMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AgentRunEntity>()
            .eq(AgentRunEntity::getStatus, STATUS_WAITING_APPROVAL).orderByAsc(AgentRunEntity::getId).last("LIMIT 500"))
            .stream().map(AgentRunEntity::getId).toList();
    }

    public AgentRunResponse getRun(Long userId, Long runId) {
        AgentRunEntity run = runMapper.selectById(runId);
        if (run == null || !userId.equals(run.getUserId())) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent run not found");
        }
        return AgentRunResponse.from(run);
    }

    public List<AgentRunEventResponse> getEventsAfter(Long userId, Long runId, Long afterSeq) {
        getRun(userId, runId);
        List<AgentRunEventEntity> events = runEventMapper.selectList(
            new LambdaQueryWrapper<AgentRunEventEntity>()
                .eq(AgentRunEventEntity::getRunId, runId)
                .gt(AgentRunEventEntity::getSeq, afterSeq != null ? afterSeq : 0L)
                .orderByAsc(AgentRunEventEntity::getSeq));
        return events.stream().map(AgentRunEventResponse::from).toList();
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedRuns() {
        runMapper.update(null, new LambdaUpdateWrapper<AgentRunEntity>()
            .in(AgentRunEntity::getStatus, STATUS_CREATED, STATUS_RUNNING)
            .set(AgentRunEntity::getStatus, STATUS_FAILED)
            .set(AgentRunEntity::getErrorMessage, "Interrupted by server restart")
            .set(AgentRunEntity::getFinishedAt, LocalDateTime.now())
            .set(AgentRunEntity::getUpdatedAt, LocalDateTime.now()));
        conversationMapper.clearAllActiveRuns();
    }
}
