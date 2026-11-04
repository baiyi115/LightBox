package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.ContentFingerprint;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import java.time.Duration;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class AsyncTaskEnqueuer {

    static final String FORCE_PAYLOAD = "{\"force\":true}";
    private static final String NOTE = "NOTE";

    private final AsyncTaskMapper asyncTaskMapper;
    private final DemoAccessPolicy demoAccessPolicy;
    private final AsyncTaskProperties properties;
    private final AiConfigService aiConfigService;
    private final AiProperties aiProperties;
    private final EmbeddingClient embeddings;
    private final LightboxMetrics metrics;
    private final AsyncTaskMqProducer mqProducer;

    public AsyncTaskEnqueuer(
            AsyncTaskMapper asyncTaskMapper,
            DemoAccessPolicy demoAccessPolicy,
            AsyncTaskProperties properties,
            AiConfigService aiConfigService,
            AiProperties aiProperties,
            EmbeddingClient embeddings,
            @Autowired(required = false) LightboxMetrics metrics,
            @Autowired(required = false) AsyncTaskMqProducer mqProducer) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.demoAccessPolicy = demoAccessPolicy;
        this.properties = properties;
        this.aiConfigService = aiConfigService;
        this.aiProperties = aiProperties;
        this.embeddings = embeddings;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
        this.mqProducer = mqProducer;
    }

    /**
     * Schedules the derived-data tasks for a note after its content changed.
     * Runs after the debounce window so continuous autosaves collapse into
     * one row per task type; disabled features enqueue nothing.
     */
    @Transactional(rollbackFor = Exception.class)
    public void enqueueNoteAiTasks(NoteEntity note) {
        if (demoAccessPolicy.isIsolatedWorkspace() || note == null || note.getId() == null) {
            return;
        }
        Duration delay = properties.getNoteAiDebounce();
        String fingerprint = ContentFingerprint.of(note);
        if (aiConfigService.isAiEnabled()) {
            enqueue(AsyncTaskType.AI_SUMMARY, NOTE, note.getId(), note.getUserId(), "{}", fingerprint, delay);
            if (aiProperties.isAutoApplyTagsEnabled()) {
                enqueue(AsyncTaskType.AI_TAGS, NOTE, note.getId(), note.getUserId(), "{}", fingerprint, delay);
            }
        }
        if (embeddings.isAvailable()) {
            enqueue(
                    AsyncTaskType.VECTOR_INDEX,
                    NOTE,
                    note.getId(),
                    note.getUserId(),
                    "{}",
                    embeddings.indexSignature(),
                    delay);
        }
    }

    /** User-requested regeneration: runs now and bypasses the "summary already current" skip. */
    @Transactional(rollbackFor = Exception.class)
    public void enqueueSummaryNow(NoteEntity note) {
        enqueue(
                AsyncTaskType.AI_SUMMARY,
                NOTE,
                note.getId(),
                note.getUserId(),
                FORCE_PAYLOAD,
                ContentFingerprint.of(note),
                Duration.ZERO);
    }

    public void enqueue(
            AsyncTaskType taskType,
            String aggregateType,
            Long aggregateId,
            Long userId,
            String payloadJson,
            String fingerprint) {
        enqueue(taskType, aggregateType, aggregateId, userId, payloadJson, fingerprint, Duration.ZERO);
    }

    /**
     * Merges into the aggregate's waiting row of the same type when there is
     * one (newest payload wins, run time moves to now + delay); otherwise
     * inserts a new row. A RUNNING row is never merged into.
     */
    public void enqueue(
            AsyncTaskType taskType,
            String aggregateType,
            Long aggregateId,
            Long userId,
            String payloadJson,
            String fingerprint,
            Duration delay) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime runAt = now.plus(delay);
        AsyncTaskEntity existing =
                asyncTaskMapper.findPendingOrRetryWaitTask(aggregateType, aggregateId, taskType.name());

        boolean merged = existing != null
                && asyncTaskMapper.mergePending(existing.getId(), payloadJson, fingerprint, runAt, now) == 1;
        if (merged) {
            notifyMq(existing.getId(), delay);
        } else {
            AsyncTaskEntity newTask = AsyncTaskEntity.builder()
                    .taskType(taskType.name())
                    .aggregateType(aggregateType)
                    .aggregateId(aggregateId)
                    .userId(userId)
                    .payloadJson(payloadJson)
                    .status(AsyncTaskStatus.PENDING.name())
                    .fingerprint(fingerprint)
                    .attempts(0)
                    .maxAttempts(properties.getMaxAttempts())
                    .nextRunAt(runAt)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            asyncTaskMapper.insert(newTask);
            log.debug("Enqueued new async task type={}, aggregateId={}", taskType, aggregateId);
            notifyMq(newTask.getId(), delay);
        }
        metrics.recordAsyncTaskEnqueued(taskType.name());
    }

    private void notifyMq(Long taskId, Duration delay) {
        if (mqProducer != null) {
            mqProducer.notifyTaskCommitted(taskId, delay);
        }
    }
}
