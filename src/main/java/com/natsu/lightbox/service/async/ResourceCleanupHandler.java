package com.natsu.lightbox.service.async;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.*;
import com.natsu.lightbox.service.ImageService;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ResourceCleanupHandler implements AsyncTaskHandler {
    private final ResourceManifestMapper manifests;
    private final NoteMapper notes;
    private final ImageService images;
    private final ObjectMapper json;

    public AsyncTaskType type() {
        return AsyncTaskType.RESOURCE_CLEANUP;
    }

    public void handle(AsyncTaskEntity task) throws Exception {
        var manifest = manifests.selectById(task.getAggregateId());
        if (manifest == null
                || "DELETED".equals(manifest.getStatus())
                || !"CLEANUP".equals(manifest.getStatus())) return;
        if (!java.util.Objects.equals(task.getUserId(), manifest.getUserId()))
            throw new IllegalStateException("Task owner does not match resource manifest");
        String prefix = images.imagePrefix() + "/" + manifest.getUserId() + "/";
        List<String> keys =
                json.readValue(manifest.getKeysJson(), new TypeReference<List<String>>() {});
        for (String key : keys) {
            if (key == null || !key.startsWith(prefix) || key.contains("..") || key.contains("\\"))
                throw new IllegalStateException("Invalid manifest owner");
            if ("OWNED".equals(manifest.getKind()) && key.contains("/releases/")) continue;
            if (notes.countOtherImageReferences(manifest.getUserId(), -1L, key) > 0) continue;
            images.deleteObjectStrict(key);
        }
        manifest.setStatus("DELETED");
        manifests.updateById(manifest);
    }
}
