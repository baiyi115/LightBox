package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiTagService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class NoteTagHandler implements AsyncTaskHandler {

    private final NoteTaskGuard guard;
    private final AiTagService tags;
    private final AiProperties aiProperties;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.AI_TAGS;
    }

    @Override
    public void handle(AsyncTaskEntity task) {
        var note = guard.currentNoteForModel(task);
        if (!aiProperties.isAutoApplyTagsEnabled()) {
            throw new TaskSkippedException("AI auto tagging is disabled");
        }
        tags.applyRecommendedTags(note);
    }
}
