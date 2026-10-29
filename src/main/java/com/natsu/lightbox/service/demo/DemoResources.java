package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.storage.ResourceManifestStore;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import java.util.*;

@Service
@RequiredArgsConstructor
public class DemoResources {
    private final ImageService images;
    private final ResourceManifestStore manifests;
    private final ObjectMapper json;

    public void queueCurrentImages(Long userId) {
        manifests.queue(
                userId, images.listByPrefixStrict(images.imagePrefix() + "/" + userId + "/"));
    }

    public DemoWorkspaceSnapshot prepare(
            DemoWorkspaceSnapshot snapshot, Long userId, boolean release) {
        JsonNode tree = json.valueToTree(snapshot);
        Set<String> sourceKeys = new LinkedHashSet<>();
        collect(tree, sourceKeys);
        if (sourceKeys.isEmpty()) return snapshot;
        String prefix =
                images.imagePrefix()
                        + "/"
                        + userId
                        + "/"
                        + (release ? "releases/" : "workspaces/")
                        + UUID.randomUUID()
                        + "/";
        Map<String, String> replacements = new LinkedHashMap<>();
        int index = 0;
        for (String source : sourceKeys)
            replacements.put(
                    source, prefix + index++ + "-" + source.substring(source.lastIndexOf('/') + 1));
        var manifest = manifests.stage(userId, replacements.values());
        for (var entry : replacements.entrySet())
            images.copyObjectStrict(entry.getKey(), entry.getValue());
        rewrite(tree, replacements);
        try {
            DemoWorkspaceSnapshot result = json.treeToValue(tree, DemoWorkspaceSnapshot.class);
            manifests.activate(manifest);
            return result;
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot rewrite resource snapshot", ex);
        }
    }

    private void collect(JsonNode node, Set<String> keys) {
        if (node.isTextual()) keys.addAll(images.extractImageObjectKeys(node.asText()));
        else node.forEach(child -> collect(child, keys));
    }

    private void rewrite(JsonNode node, Map<String, String> replacements) {
        if (node instanceof ObjectNode object) {
            var fields = new ArrayList<String>();
            object.fieldNames().forEachRemaining(fields::add);
            for (String field : fields) {
                JsonNode child = object.get(field);
                if (child.isTextual()) object.put(field, replace(child.asText(), replacements));
                else rewrite(child, replacements);
            }
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                if (array.get(i).isTextual())
                    array.set(i, TextNode.valueOf(replace(array.get(i).asText(), replacements)));
                else rewrite(array.get(i), replacements);
            }
        }
    }

    private String replace(String text, Map<String, String> replacements) {
        for (var entry : replacements.entrySet())
            text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }
}
