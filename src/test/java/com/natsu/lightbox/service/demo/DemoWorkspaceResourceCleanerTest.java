package com.natsu.lightbox.service.demo;

import static org.mockito.Mockito.verify;

import com.natsu.lightbox.service.NoteCacheService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoWorkspaceResourceCleanerTest {

    @Mock private NoteCacheService cacheService;

    @Test
    void cleanupShouldRemoveOnlySessionUserResources() {
        new DemoWorkspaceResourceCleaner(cacheService).cleanup(new DemoCleanupTarget("session-1", 7L));

        verify(cacheService).evictNoteLists(7L);
        verify(cacheService).evict("lightbox:ai-search:version:7");
        verify(cacheService).evict("lightbox:demo:ai:session:session-1");
        verify(cacheService).evictByPrefix("lightbox:ai-search:answer:7:");
        verify(cacheService).evictByPrefix("agent:action:7:");
    }
}
