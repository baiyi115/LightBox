package com.natsu.lightbox.service.storage;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.ResourceManifestEntity;
import com.natsu.lightbox.mapper.ResourceManifestMapper;
import com.natsu.lightbox.service.async.*;

import lombok.RequiredArgsConstructor;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ResourceManifestStore {
    private final ResourceManifestMapper manifests;
    private final AsyncTaskEnqueuer enqueuer;
    private final ObjectMapper json;

    private ResourceManifestEntity create(
            Long userId, Collection<String> keys, String kind, String status) {
        try {
            var record = new ResourceManifestEntity();
            record.setUserId(userId);
            record.setKeysJson(json.writeValueAsString(keys));
            record.setKind(kind);
            record.setStatus(status);
            record.setCreatedAt(LocalDateTime.now());
            manifests.insert(record);
            return record;
        } catch (Exception ex) {
            throw new IllegalStateException("Resource manifest persistence failed", ex);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ResourceManifestEntity stage(Long userId, Collection<String> keys) {
        return create(userId, keys, "STAGING", "STAGING");
    }

    @Transactional
    public void activate(ResourceManifestEntity manifest) {
        manifest.setStatus("ACTIVE");
        manifests.updateById(manifest);
    }

    @Transactional
    public void queue(Long userId, Collection<String> keys) {
        if (keys == null || keys.isEmpty()) return;
        enqueue(create(userId, keys, "OWNED", "CLEANUP"));
    }

    private void enqueue(ResourceManifestEntity manifest) {
        enqueuer.enqueue(
                AsyncTaskType.RESOURCE_CLEANUP,
                "RESOURCE_MANIFEST",
                manifest.getId(),
                manifest.getUserId(),
                "{}",
                null);
    }

    @Scheduled(fixedDelay = 3600000)
    @Transactional
    public void reclaimStaging() {
        var expired =
                manifests.selectList(
                        new LambdaQueryWrapper<ResourceManifestEntity>()
                                .eq(ResourceManifestEntity::getStatus, "STAGING")
                                .lt(
                                        ResourceManifestEntity::getCreatedAt,
                                        LocalDateTime.now().minusDays(1))
                                .last("LIMIT 100"));
        for (var manifest : expired) {
            manifest.setStatus("CLEANUP");
            manifests.updateById(manifest);
            enqueue(manifest);
        }
    }
}
