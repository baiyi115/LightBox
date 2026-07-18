package com.natsu.lightbox.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import com.natsu.lightbox.service.ai.AIPipelineService;
import com.natsu.lightbox.service.search.NoteSearchService;

@ExtendWith(MockitoExtension.class)
class NoteMutationSideEffectsTest {

    @Mock private NoteSearchService noteSearchService;
    @Mock private AIPipelineService aiPipelineService;
    @Mock private AfterCommitExecutor afterCommitExecutor;
    @Mock private NoteCacheService cacheService;
    @Mock private DemoAccessPolicy demoAccessPolicy;

    private NoteMutationSideEffects sideEffects;

    @BeforeEach
    void setUp() {
        sideEffects = new NoteMutationSideEffects(
            noteSearchService, aiPipelineService, afterCommitExecutor, cacheService, demoAccessPolicy);
    }

    @Test
    void isolatedWorkspaceShouldSkipSearchAndAutomaticAiSideEffects() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);

        sideEffects.afterCreate(note());

        verify(afterCommitExecutor, never()).execute(eq("note-search-sync"), any(Runnable.class));
        verify(afterCommitExecutor, never()).execute(eq("ai-pipeline"), any(Runnable.class));
        verify(afterCommitExecutor).execute(eq("cache-evict-note-list"), any(Runnable.class));
    }

    @Test
    void normalWorkspaceShouldKeepExistingSideEffects() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);

        sideEffects.afterCreate(note());

        verify(afterCommitExecutor).execute(eq("note-search-sync"), any(Runnable.class));
        verify(afterCommitExecutor).execute(eq("ai-pipeline"), any(Runnable.class));
        verify(afterCommitExecutor).execute(eq("cache-evict-note-list"), any(Runnable.class));
    }

    private NoteEntity note() {
        NoteEntity note = new NoteEntity();
        note.setId(1L);
        note.setUserId(2L);
        return note;
    }
}
