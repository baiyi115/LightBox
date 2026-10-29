package com.natsu.lightbox.service.demo;

import static org.mockito.Mockito.verify;

import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.NoteCacheService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoWorkspaceResourceCleanerTest {

    @Mock private NoteCacheService cacheService;
    @Mock private ImageService imageService;

    @Test
    void cleanupShouldRemoveOnlySessionUserResources() {
        DemoCleanupTarget target = new DemoCleanupTarget("session-1", 7L, List.of(10L, 11L));

        new DemoWorkspaceResourceCleaner(cacheService, imageService).cleanup(target);

        verify(cacheService).evictByPrefix("lightbox:note:detail:7:");
        verify(cacheService).evictByPrefix("lightbox:note:list:7:");
        verify(cacheService).evict("lightbox:tag:list:7", "lightbox:ai-search:version:7");
        verify(cacheService).evict("lightbox:demo:ai:session:session-1");
        verify(cacheService).evictByPrefix("lightbox:ai-search:answer:7:");
        verify(cacheService).evictByPrefix("agent:action:7:");
        verify(cacheService).evict("lightbox:note:keywords:10", "lightbox:note:keywords:11");
        verify(imageService, org.mockito.Mockito.never()).deleteUserImages(7L);
    }
}
