package com.natsu.lightbox.service;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.AiSearchCacheService;
import org.springframework.stereotype.Component;

@Component
public class NoteMutationSideEffects {

    private final AsyncTaskEnqueuer asyncTaskEnqueuer;
    private final AfterCommitExecutor afterCommitExecutor;
    private final NoteCacheService cacheService;
    private final DemoAccessPolicy demoAccessPolicy;
    private final AiSearchCacheService aiSearchCacheService;

    public NoteMutationSideEffects(AsyncTaskEnqueuer asyncTaskEnqueuer,
                                   AfterCommitExecutor afterCommitExecutor,
                                   NoteCacheService cacheService,
                                   DemoAccessPolicy demoAccessPolicy,
                                   AiSearchCacheService aiSearchCacheService) {
        this.asyncTaskEnqueuer = asyncTaskEnqueuer;
        this.afterCommitExecutor = afterCommitExecutor;
        this.cacheService = cacheService;
        this.demoAccessPolicy = demoAccessPolicy;
        this.aiSearchCacheService = aiSearchCacheService;
    }

    public void afterCreate(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueAiPipeline(note);
            scheduleAiCacheInvalidation(note.getUserId());
        }
        scheduleListCacheEvict(note.getUserId());
    }

    public void afterContentChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueAiPipeline(note);
            scheduleAiCacheInvalidation(note.getUserId());
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterIndexMetadataChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleAiCacheInvalidation(note.getUserId());
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterDelete(Long noteId, Long userId) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleAiCacheInvalidation(userId);
        }
        scheduleNoteCachesEvict(userId, noteId);
    }

    /**
     * Deletes the given MinIO objects after the purge transaction commits, so a
     * rollback never removes images a still-committed note still references.
     */
    public void scheduleOrphanImageCleanup(java.util.Collection<String> objectKeys, ImageService imageService) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return;
        }
        afterCommitExecutor.execute("purge-orphan-images",
            () -> imageService.deleteObjects(objectKeys));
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

    private void scheduleAiCacheInvalidation(Long userId) {
        afterCommitExecutor.execute("ai-cache-version-bump",
            () -> aiSearchCacheService.invalidateAiAnswerCaches(userId));
    }
}
