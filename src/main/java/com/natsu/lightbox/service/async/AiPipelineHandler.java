package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AIPipelineService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AiPipelineHandler implements AsyncTaskHandler {

    private final AIPipelineService aiPipelineService;
    private final NoteMapper noteMapper;

    @org.springframework.beans.factory.annotation.Autowired
    private com.natsu.lightbox.service.ai.AiConfigService config;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.AI_PIPELINE;
    }

    @Override
    public void handle(AsyncTaskEntity task) {
        NoteEntity note = noteMapper.selectById(task.getAggregateId());
        if (note == null || note.getDeletedAt() != null || !task.getUserId().equals(note.getUserId())) {
            log.info("Skip AI pipeline for deleted or nonexistent noteId={}", task.getAggregateId());
            throw new TaskSkippedException("Note deleted, missing, foreign or superseded");
        }
        String currentFingerprint = aiPipelineService.fingerprint(note);
        if (task.getFingerprint() != null && !task.getFingerprint().equals(currentFingerprint)) {
            log.info("Skip AI pipeline for noteId={}, task fingerprint={} does not match current={}",
                task.getAggregateId(), task.getFingerprint(), currentFingerprint);
            throw new TaskSkippedException("Note deleted, missing, foreign or superseded");
        }
        if (config != null && !config.isAiEnabled()) throw new TaskSkippedException("AI is disabled");
        if ((note.getTitle() == null || note.getTitle().isBlank()) && (note.getContentPlain() == null || note.getContentPlain().isBlank()))
            throw new TaskSkippedException("Note is empty");
        aiPipelineService.processNoteSync(note);
    }
}
