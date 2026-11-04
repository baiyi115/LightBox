package com.natsu.lightbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.async.AsyncTaskEnqueuer;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.AiSearchCacheService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NoteMutationSideEffectsTest {

    @Mock private AsyncTaskEnqueuer asyncTaskEnqueuer;
    @Mock private AfterCommitExecutor afterCommitExecutor;
    @Mock private NoteCacheService cacheService;
    @Mock private DemoAccessPolicy demoAccessPolicy;
    @Mock private AiSearchCacheService aiSearchCacheService;

    private NoteMutationSideEffects sideEffects;

    @BeforeEach
    void setUp() {
        sideEffects = new NoteMutationSideEffects(
            asyncTaskEnqueuer, afterCommitExecutor, cacheService, demoAccessPolicy, aiSearchCacheService);
    }

    @Test
    void isolatedWorkspaceShouldSkipSearchAndAutomaticAiSideEffects() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);

        sideEffects.afterCreate(note());

        verify(asyncTaskEnqueuer, never()).enqueueNoteAiTasks(any(NoteEntity.class));
        verify(afterCommitExecutor).execute(eq("cache-evict-note-list"), any(Runnable.class));
    }

    @Test
    void normalWorkspaceShouldKeepExistingSideEffects() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);

        sideEffects.afterCreate(note());

        verify(asyncTaskEnqueuer).enqueueNoteAiTasks(any(NoteEntity.class));
        verify(afterCommitExecutor).execute(eq("cache-evict-note-list"), any(Runnable.class));
    }

    @Test
    void afterDeleteShouldEnqueueSearchDeleteAndEvictCache() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);

        sideEffects.afterDelete(1L, 2L);

        verify(afterCommitExecutor).execute(eq("cache-evict-note"), any(Runnable.class));
        verify(afterCommitExecutor).execute(eq("cache-evict-note-list"), any(Runnable.class));
    }

    private NoteEntity note() {
        NoteEntity note = new NoteEntity();
        note.setId(1L);
        note.setUserId(2L);
        return note;
    }
}
