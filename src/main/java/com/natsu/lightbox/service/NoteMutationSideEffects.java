package com.natsu.lightbox.service;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import org.springframework.stereotype.Component;

@Component
public class NoteMutationSideEffects {

    private final AsyncTaskEnqueuer asyncTaskEnqueuer;
    private final AfterCommitExecutor afterCommitExecutor;
    private final NoteCacheService cacheService;
    private final DemoAccessPolicy demoAccessPolicy;

    public NoteMutationSideEffects(AsyncTaskEnqueuer asyncTaskEnqueuer,
                                   AfterCommitExecutor afterCommitExecutor,
                                   NoteCacheService cacheService,
                                   DemoAccessPolicy demoAccessPolicy) {
        this.asyncTaskEnqueuer = asyncTaskEnqueuer;
        this.afterCommitExecutor = afterCommitExecutor;
        this.cacheService = cacheService;
        this.demoAccessPolicy = demoAccessPolicy;
    }

    public void afterCreate(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueSearchSync(note);
            asyncTaskEnqueuer.enqueueAiPipeline(note);
        }
        scheduleListCacheEvict(note.getUserId());
    }

    public void afterContentChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueSearchSync(note);
            asyncTaskEnqueuer.enqueueAiPipeline(note);
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterIndexMetadataChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueSearchSync(note);
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterDelete(Long noteId, Long userId) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueSearchDelete(noteId, userId);
        }
        scheduleNoteCachesEvict(userId, noteId);
    }

    public void afterTagChange(Long noteId, Long userId) {
        scheduleNoteCachesEvict(userId, noteId);
    }

    private void scheduleNoteCachesEvict(Long userId, Long noteId) {
        afterCommitExecutor.execute("cache-evict-note",
            () -> cacheService.evict(NoteCacheService.noteDetailKey(userId, noteId)));
        scheduleListCacheEvict(userId);
    }

    private void scheduleListCacheEvict(Long userId) {
        afterCommitExecutor.execute("cache-evict-note-list",
            () -> cacheService.evictByPrefix(NoteCacheService.noteListPrefix(userId)));
    }
}
