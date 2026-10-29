package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.search.vector.VectorSearchService;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class VectorIndexHandler implements AsyncTaskHandler {
    private final NoteMapper notes;
    private final VectorSearchService vectors;

    public AsyncTaskType type() {
        return AsyncTaskType.VECTOR_INDEX;
    }

    public void handle(AsyncTaskEntity task) {
        var note = notes.selectById(task.getAggregateId());
        if (note == null
                || note.getDeletedAt() != null
                || !task.getUserId().equals(note.getUserId()))
            throw new TaskSkippedException("Note missing, deleted or foreign");
        if (!vectors.isAvailable())
            throw new TaskSkippedException("Embedding is disabled or unconfigured");
        vectors.indexNote(note.getUserId(), note.getId(), note.getTitle(), note.getContentPlain());
    }
}
