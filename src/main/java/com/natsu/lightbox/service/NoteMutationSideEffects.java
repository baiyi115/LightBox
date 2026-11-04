package com.natsu.lightbox.service;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.AiSearchCacheService;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import com.natsu.lightbox.service.storage.ResourceManifestStore;
import java.util.Collection;
import org.springframework.stereotype.Component;

@Component
public class NoteMutationSideEffects {

    private final AsyncTaskEnqueuer asyncTaskEnqueuer;
    private final AfterCommitExecutor afterCommitExecutor;
    private final NoteCacheService cacheService;
    private final DemoAccessPolicy demoAccessPolicy;
    private final AiSearchCacheService aiSearchCacheService;
    private final ResourceManifestStore resourceManifests;
    private final VectorSearchService vectorSearchService;

    public NoteMutationSideEffects(AsyncTaskEnqueuer asyncTaskEnqueuer,
                                   AfterCommitExecutor afterCommitExecutor,
                                   NoteCacheService cacheService,
                                   DemoAccessPolicy demoAccessPolicy,
                                   AiSearchCacheService aiSearchCacheService,
                                   ResourceManifestStore resourceManifests,
                                   VectorSearchService vectorSearchService) {
        this.asyncTaskEnqueuer = asyncTaskEnqueuer;
        this.afterCommitExecutor = afterCommitExecutor;
        this.cacheService = cacheService;
        this.demoAccessPolicy = demoAccessPolicy;
        this.aiSearchCacheService = aiSearchCacheService;
        this.resourceManifests = resourceManifests;
        this.vectorSearchService = vectorSearchService;
    }

    public void afterCreate(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueNoteAiTasks(note);
            scheduleAiCacheInvalidation(note.getUserId());
        }
        cacheService.evictNoteLists(note.getUserId());
    }

    public void afterContentChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            asyncTaskEnqueuer.enqueueNoteAiTasks(note);
            scheduleAiCacheInvalidation(note.getUserId());
        }
        cacheService.evictNoteLists(note.getUserId());
    }

    public void afterIndexMetadataChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleAiCacheInvalidation(note.getUserId());
        }
        cacheService.evictNoteLists(note.getUserId());
    }

    public void afterDelete(Long noteId, Long userId) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleAiCacheInvalidation(userId);
            afterCommitExecutor.execute("vector-delete-note",
                () -> vectorSearchService.deleteNote(userId, noteId));
        }
        cacheService.evictNoteLists(userId);
    }

    /**
     * Deletes the given MinIO objects after the purge transaction commits, so a
     * rollback never removes images a still-committed note still references.
     */
    public void scheduleOrphanImageCleanup(Long ownerId, Collection<String> objectKeys, ImageService imageService) {
        if (objectKeys == null || objectKeys.isEmpty()) {
            return;
        }
        resourceManifests.queue(ownerId, imageService.ownedDeletableKeys(ownerId, objectKeys));
    }

    private void scheduleAiCacheInvalidation(Long userId) {
        afterCommitExecutor.execute("ai-cache-version-bump",
            () -> aiSearchCacheService.invalidateAiAnswerCaches(userId));
    }
}
