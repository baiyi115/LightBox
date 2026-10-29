package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.NoteCacheService;
import org.springframework.stereotype.Service;

@Service
public class DemoWorkspaceResourceCleaner {

    private final NoteCacheService cacheService;
    private final ImageService imageService;

    public DemoWorkspaceResourceCleaner(NoteCacheService cacheService, ImageService imageService) {
        this.cacheService = cacheService;
        this.imageService = imageService;
    }

    public void cleanup(DemoCleanupTarget target) {
        if (target == null) {
            return;
        }
        Long userId = target.userId();
        cleanupWorkspace(userId, target.noteIds());
        cacheService.evict("lightbox:demo:ai:session:" + target.sessionId());
    }

    public void cleanupWorkspace(Long userId, java.util.List<Long> noteIds) {
        cacheService.evictByPrefix(NoteCacheService.noteDetailPrefix(userId));
        cacheService.evictByPrefix(NoteCacheService.noteListPrefix(userId));
        cacheService.evict(
            NoteCacheService.tagListKey(userId),
            "lightbox:ai-search:version:" + userId);
        cacheService.evictByPrefix("lightbox:ai-search:answer:" + userId + ":");
        cacheService.evictByPrefix("agent:action:" + userId + ":");
        if (!noteIds.isEmpty()) {
            String[] keywordKeys = noteIds.stream()
                .map(noteId -> "lightbox:note:keywords:" + noteId)
                .toArray(String[]::new);
            cacheService.evict(keywordKeys);
        }
        // Images are reclaimed by RESOURCE_CLEANUP tasks, never a whole live prefix.
    }
}
