package com.natsu.lightbox.service.async;

import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class VectorIndexHandler implements AsyncTaskHandler {

    private final NoteTaskGuard guard;
    private final VectorSearchService vectors;
    private final EmbeddingClient embeddings;

    @Override
    public AsyncTaskType type() {
        return AsyncTaskType.VECTOR_INDEX;
    }

    /**
     * The fingerprint of a vector task is the embedding signature it was
     * queued for; content freshness is checked again inside indexNote.
     */
    @Override
    public void handle(AsyncTaskEntity task) {
        var note = guard.ownedNote(task);
        if (!vectors.isAvailable()) {
            throw new TaskSkippedException("Embedding is disabled or unconfigured");
        }
        if (task.getFingerprint() != null && !task.getFingerprint().equals(embeddings.indexSignature())) {
            throw new TaskSkippedException("Embedding model changed after the task was enqueued");
        }
        vectors.indexNote(note.getUserId(), note.getId(), note.getTitle(), note.getContentPlain());
    }
}
