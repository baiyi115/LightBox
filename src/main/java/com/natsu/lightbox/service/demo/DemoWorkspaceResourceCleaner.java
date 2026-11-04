package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.service.NoteCacheService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Drops Redis state of a demo workspace whose rows were just removed or replaced. */
@Service
@RequiredArgsConstructor
public class DemoWorkspaceResourceCleaner {

    private final NoteCacheService cacheService;

    public void cleanup(DemoCleanupTarget target) {
        if (target == null) {
            return;
        }
        cleanupWorkspace(target.userId());
        cacheService.evict("lightbox:demo:ai:session:" + target.sessionId());
    }

    public void cleanupWorkspace(Long userId) {
        cacheService.evictNoteLists(userId);
        cacheService.evict("lightbox:ai-search:version:" + userId);
        cacheService.evictByPrefix("lightbox:ai-search:answer:" + userId + ":");
        cacheService.evictByPrefix("agent:action:" + userId + ":");
        // Images are reclaimed by RESOURCE_CLEANUP tasks, never a whole live prefix.
    }
}
