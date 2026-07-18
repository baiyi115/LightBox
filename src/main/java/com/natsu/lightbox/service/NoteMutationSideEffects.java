package com.natsu.lightbox.service;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.search.NoteSearchDocuments;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import org.springframework.stereotype.Component;

@Component
public class NoteMutationSideEffects {

    private final NoteSearchService noteSearchService;
    private final AIPipelineService aiPipelineService;
    private final AfterCommitExecutor afterCommitExecutor;
    private final NoteCacheService cacheService;
    private final DemoAccessPolicy demoAccessPolicy;

    public NoteMutationSideEffects(NoteSearchService noteSearchService,
                                   AIPipelineService aiPipelineService,
                                   AfterCommitExecutor afterCommitExecutor,
                                   NoteCacheService cacheService,
                                   DemoAccessPolicy demoAccessPolicy) {
        this.noteSearchService = noteSearchService;
        this.aiPipelineService = aiPipelineService;
        this.afterCommitExecutor = afterCommitExecutor;
        this.cacheService = cacheService;
        this.demoAccessPolicy = demoAccessPolicy;
    }

    public void afterCreate(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleSearchSync(note);
            scheduleAiPipeline(note);
        }
        scheduleListCacheEvict(note.getUserId());
    }

    public void afterContentChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleSearchSync(note);
            scheduleAiPipeline(note);
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterIndexMetadataChange(NoteEntity note) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleSearchSync(note);
        }
        scheduleNoteCachesEvict(note.getUserId(), note.getId());
    }

    public void afterDelete(Long noteId, Long userId) {
        if (!demoAccessPolicy.isIsolatedWorkspace()) {
            scheduleSearchDelete(noteId, userId);
        }
        scheduleNoteCachesEvict(userId, noteId);
    }

    public void afterTagChange(Long noteId, Long userId) {
        scheduleNoteCachesEvict(userId, noteId);
    }

    private void scheduleSearchSync(NoteEntity note) {
        afterCommitExecutor.execute("note-search-sync",
            () -> noteSearchService.sync(NoteSearchDocuments.from(note)));
    }

    private void scheduleSearchDelete(Long noteId, Long userId) {
        afterCommitExecutor.execute("note-search-delete",
            () -> noteSearchService.delete(noteId, userId));
    }

    private void scheduleAiPipeline(NoteEntity note) {
        afterCommitExecutor.execute("ai-pipeline",
            () -> aiPipelineService.afterNoteSaved(note));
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
