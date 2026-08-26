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

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.AI_PIPELINE;
    }

    @Override
    public void handle(AsyncTaskEntity task) {
        NoteEntity note = noteMapper.selectById(task.getAggregateId());
        if (note == null || note.getDeletedAt() != null) {
            log.info("Skip AI pipeline for deleted or nonexistent noteId={}", task.getAggregateId());
            return;
        }
        String currentFingerprint = aiPipelineService.fingerprint(note);
        if (task.getFingerprint() != null && !task.getFingerprint().equals(currentFingerprint)) {
            log.info("Skip AI pipeline for noteId={}, task fingerprint={} does not match current={}",
                task.getAggregateId(), task.getFingerprint(), currentFingerprint);
            return;
        }
        aiPipelineService.processNoteSync(note);
    }
}
