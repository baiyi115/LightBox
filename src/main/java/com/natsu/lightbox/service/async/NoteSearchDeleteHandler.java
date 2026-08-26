package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.service.search.NoteSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NoteSearchDeleteHandler implements AsyncTaskHandler {

    private final NoteSearchService noteSearchService;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.NOTE_SEARCH_DELETE;
    }

    @Override
    public void handle(AsyncTaskEntity task) {
        noteSearchService.delete(task.getAggregateId(), task.getUserId());
    }
}
