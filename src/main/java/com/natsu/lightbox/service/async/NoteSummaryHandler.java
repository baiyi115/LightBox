package com.natsu.lightbox.service.async;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.ai.AiSummaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class NoteSummaryHandler implements AsyncTaskHandler {

    private final NoteTaskGuard guard;
    private final AiSummaryService summaries;
    private final ObjectMapper objectMapper;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.AI_SUMMARY;
    }

    @Override
    public void handle(AsyncTaskEntity task) {
        NoteEntity note = guard.currentNoteForModel(task);
        // An edit reverted before the debounce fired leaves the summary valid;
        // only an explicit "regenerate" pays for an identical call.
        if (!isForced(task) && AiSummaryService.isCurrent(note)) {
            throw new TaskSkippedException("Summary already matches the current content");
        }
        summaries.generateSummary(note);
    }

    private boolean isForced(AsyncTaskEntity task) {
        // MySQL re-serialises JSON columns, so compare the parsed value, not the text.
        if (task.getPayloadJson() == null) {
            return false;
        }
        try {
            return objectMapper.readTree(task.getPayloadJson()).path("force").asBoolean(false);
        } catch (JsonProcessingException ex) {
            return false;
        }
    }
}
