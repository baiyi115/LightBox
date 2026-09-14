package com.natsu.lightbox.service.async;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import java.time.LocalDateTime;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class AsyncTaskEnqueuer {

    private final AsyncTaskMapper asyncTaskMapper;
    private final AIPipelineService aiPipelineService;
    private final DemoAccessPolicy demoAccessPolicy;
    private final AsyncTaskProperties properties;
    private final ObjectMapper objectMapper;
    private final LightboxMetrics metrics;
    private final AsyncTaskMqProducer mqProducer;

    @Autowired
    public AsyncTaskEnqueuer(AsyncTaskMapper asyncTaskMapper,
                             AIPipelineService aiPipelineService,
                             DemoAccessPolicy demoAccessPolicy,
                             AsyncTaskProperties properties,
                             ObjectMapper objectMapper,
                             @Autowired(required = false) LightboxMetrics metrics,
                             @Autowired(required = false) AsyncTaskMqProducer mqProducer) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.aiPipelineService = aiPipelineService;
        this.demoAccessPolicy = demoAccessPolicy;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
        this.mqProducer = mqProducer;
    }

    public AsyncTaskEnqueuer(AsyncTaskMapper asyncTaskMapper,
                             AIPipelineService aiPipelineService,
                             DemoAccessPolicy demoAccessPolicy,
                             AsyncTaskProperties properties,
                             ObjectMapper objectMapper) {
        this(asyncTaskMapper, aiPipelineService, demoAccessPolicy, properties, objectMapper, null, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public void enqueueAiPipeline(NoteEntity note) {
        if (demoAccessPolicy.isIsolatedWorkspace() || note == null || note.getId() == null) {
            return;
        }
        try {
            String fingerprint = aiPipelineService.fingerprint(note);
            String payloadJson = objectMapper.writeValueAsString(Map.of("noteId", note.getId(), "fingerprint", fingerprint));
            enqueue(AsyncTaskType.AI_PIPELINE, "NOTE", note.getId(), note.getUserId(), payloadJson, fingerprint);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize AI pipeline payload", ex);
        }
    }

    public void enqueue(AsyncTaskType taskType, String aggregateType, Long aggregateId, Long userId,
                        String payloadJson, String fingerprint) {
        LocalDateTime now = LocalDateTime.now();
        AsyncTaskEntity existing = asyncTaskMapper.findPendingOrRetryWaitTask(
            aggregateType, aggregateId, taskType.name());

        if (existing != null) {
            existing.setPayloadJson(payloadJson);
            existing.setFingerprint(fingerprint);
            existing.setAttempts(0);
            existing.setNextRunAt(now);
            existing.setStatus(AsyncTaskStatus.PENDING.name());
            existing.setLastError(null);
            existing.setUpdatedAt(now);
            asyncTaskMapper.updateById(existing);
            log.debug("Merged async task id={}, type={}, aggregateId={}", existing.getId(), taskType, aggregateId);
            notifyMq(existing.getId());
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
                .nextRunAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();
            asyncTaskMapper.insert(newTask);
            log.debug("Enqueued new async task type={}, aggregateId={}", taskType, aggregateId);
            notifyMq(newTask.getId());
        }
        metrics.recordAsyncTaskEnqueued(taskType.name());
    }

    private void notifyMq(Long taskId) {
        if (mqProducer != null) {
            mqProducer.notifyTaskCommitted(taskId);
        }
    }
}
