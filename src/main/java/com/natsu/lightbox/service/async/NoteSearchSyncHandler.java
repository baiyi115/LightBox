package com.natsu.lightbox.service.async;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.service.search.NoteSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NoteSearchSyncHandler implements AsyncTaskHandler {

    private final NoteSearchService noteSearchService;
    private final ObjectMapper objectMapper;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.NOTE_SEARCH_SYNC;
    }

    @Override
    public void handle(AsyncTaskEntity task) throws Exception {
        NoteDocument document = objectMapper.readValue(task.getPayloadJson(), NoteDocument.class);
        noteSearchService.sync(document);
    }
}
