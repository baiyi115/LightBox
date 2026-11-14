package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AgentRunEventEntity;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import java.time.LocalDateTime;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Serializes durable events on the run row; a cursor is never published before commit. */
@Service
public class AgentRunEventWriter {
    private static final Logger log = LoggerFactory.getLogger(AgentRunEventWriter.class);
    private final AgentRunMapper runs;
    private final AgentRunEventMapper events;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate required;
    private final TransactionTemplate independent;

    public AgentRunEventWriter(
            AgentRunMapper runs,
            AgentRunEventMapper events,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.runs = runs;
        this.events = events;
        this.objectMapper = objectMapper;
        this.required = new TransactionTemplate(transactionManager);
        this.independent = new TransactionTemplate(transactionManager);
        this.independent.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void publish(Long runId, AgentEvent event, Consumer<AgentEvent> publisher) {
        // Register outside REQUIRED so failures in an existing caller transaction are
        // marked only after its locks are released, never by a deadlocking nested write.
        boolean outerTransaction = TransactionSynchronizationManager.isActualTransactionActive();
        if (outerTransaction) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) markIncomplete(runId);
                }
            });
        }
        java.util.concurrent.atomic.AtomicBoolean committed = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            required.executeWithoutResult(status -> {
                var run = runs.lockRun(runId);
                if (run == null) throw new IllegalStateException("Agent run not found");
                long previous = Math.max(
                        run.getLastEventSeq() == null ? 0 : run.getLastEventSeq(), events.selectMaxSeqForUpdate(runId));
                long seq = Math.addExact(previous, 1);
                if (runs.advanceEventSequence(runId, seq) != 1)
                    throw new IllegalStateException("Cannot advance agent event sequence");
                AgentEvent persisted = event.withRunSeq(runId, seq);
                AgentRunEventEntity row = new AgentRunEventEntity();
                row.setRunId(runId);
                row.setSeq(seq);
                row.setEventType(event.type());
                try {
                    row.setPayloadJson(objectMapper.writeValueAsString(publicEvent(persisted, objectMapper)));
                } catch (JsonProcessingException ex) {
                    throw new IllegalStateException("Cannot serialize agent event", ex);
                }
                row.setCreatedAt(LocalDateTime.now());
                if (events.insert(row) != 1) throw new IllegalStateException("Agent event was not inserted");
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        committed.set(true);
                        publisher.accept(persisted);
                    }
                });
            });
        } catch (RuntimeException ex) {
            // A subscriber failure after commit does not make persisted history incomplete.
            if (!outerTransaction && !committed.get()) markIncomplete(runId);
            throw ex;
        }
    }

    static AgentEvent publicEvent(AgentEvent event, ObjectMapper json) {
        String data = event.data();
        if ("tool_call".equals(event.type())) data = "{}";
        else if ("tool_result".equals(event.type())) data = "工具步骤已记录；正文通过证据接口核验。";
        else if ("references".equals(event.type())) {
            try {
                var wrapper = json.createObjectNode();
                wrapper.set("references", json.readTree(data));
                data = json.readTree(AgentEvidenceService.publicMetadata(wrapper.toString(), json))
                        .path("references")
                        .toString();
            } catch (Exception ex) {
                data = "[]";
            }
        } else if ("action_request".equals(event.type())) {
            try {
                var action = (com.fasterxml.jackson.databind.node.ObjectNode) json.readTree(data);
                action.remove(java.util.List.of("baseContentMd", "contentMd", "contentPreview"));
                data = action.toString();
            } catch (Exception ex) {
                data = "{}";
            }
        }
        return new AgentEvent(event.type(), event.id(), event.name(), data, event.runId(), event.seq());
    }

    private void markIncomplete(Long runId) {
        try {
            independent.executeWithoutResult(status -> runs.markEventsIncomplete(runId));
        } catch (RuntimeException ex) {
            log.error("Cannot mark incomplete agent history for runId={}", runId, ex);
        }
    }
}
