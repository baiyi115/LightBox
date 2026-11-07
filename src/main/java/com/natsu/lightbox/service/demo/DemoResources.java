package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.natsu.lightbox.service.ImageService;
import com.natsu.lightbox.service.storage.ResourceManifestStore;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DemoResources {
    private final ImageService images;
    private final ResourceManifestStore manifests;
    private final ObjectMapper json;

    public void queueCurrentImages(Long userId) {
        manifests.queue(userId, images.listByPrefixStrict(images.imagePrefix() + "/" + userId + "/"));
    }

    /**
     * Uploads made by a visitor land directly under their user prefix. The pages
     * cloned from the release keep their images under workspaces/ or releases/,
     * which are rewritten copies and must survive a workspace recycle.
     */
    public void queueSessionUploads(Long userId) {
        String root = images.imagePrefix() + "/" + userId + "/";
        var uploads = images.listByPrefixStrict(root).stream()
                .filter(key -> !key.contains("/workspaces/")
                        && !key.contains("/releases/")
                        && !key.contains("/imports/"))
                .toList();
        manifests.queue(userId, uploads);
    }

    public DemoWorkspaceSnapshot prepare(DemoWorkspaceSnapshot snapshot, Long userId, boolean release) {
        return prepareWorkspace(snapshot, userId, release).snapshot();
    }

    /**
     * Copies the snapshot's images under a fixed workspace prefix and returns the
     * rewritten snapshot together with the key mapping. The mapping is stored with
     * the Demo baseline so a later restore can regenerate the same content without
     * copying the images again.
     */
    public PreparedWorkspace prepareWorkspace(DemoWorkspaceSnapshot snapshot, Long userId, boolean release) {
        JsonNode tree = json.valueToTree(snapshot);
        Set<String> sourceKeys = new LinkedHashSet<>();
        collect(tree, sourceKeys);
        if (sourceKeys.isEmpty()) return new PreparedWorkspace(snapshot, Map.of());
        String prefix = images.imagePrefix()
                + "/"
                + userId
                + "/"
                + (release ? "releases/" : "workspaces/")
                + UUID.randomUUID()
                + "/";
        Map<String, String> replacements = new LinkedHashMap<>();
        int index = 0;
        for (String source : sourceKeys)
            replacements.put(source, prefix + index++ + "-" + source.substring(source.lastIndexOf('/') + 1));
        var manifest = manifests.stage(userId, replacements.values());
        for (var entry : replacements.entrySet()) images.copyObjectStrict(entry.getKey(), entry.getValue());
        rewrite(tree, replacements);
        try {
            DemoWorkspaceSnapshot result = json.treeToValue(tree, DemoWorkspaceSnapshot.class);
            manifests.activate(manifest);
            return new PreparedWorkspace(result, Map.copyOf(replacements));
        } catch (Exception ex) {
            throw new IllegalStateException("Cannot rewrite resource snapshot", ex);
        }
    }

    /** Re-applies the workspace image mapping recorded by {@link #prepareWorkspace}. */
    public DemoWorkspaceSnapshot applyReplacements(DemoWorkspaceSnapshot snapshot, Map<String, String> replacements) {
        if (replacements == null || replacements.isEmpty()) return snapshot;
        return new DemoWorkspaceSnapshot(
                snapshot.schemaVersion(),
                snapshot.folders(),
                snapshot.tags(),
                snapshot.notes().stream()
                        .map(note -> new DemoWorkspaceSnapshot.NoteItem(
                                note.key(),
                                note.title(),
                                replace(note.contentMd(), replacements),
                                replace(note.contentPlain(), replacements),
                                note.folderKey(),
                                note.parentKey(),
                                note.sortOrder(),
                                note.pinned(),
                                note.summary(),
                                note.createdAt(),
                                note.updatedAt(),
                                note.icon(),
                                note.cover()))
                        .toList(),
                snapshot.noteTags(),
                snapshot.revisions().stream()
                        .map(revision -> new DemoWorkspaceSnapshot.RevisionItem(
                                revision.noteKey(),
                                revision.versionNo(),
                                revision.title(),
                                replace(revision.contentMd(), replacements),
                                replace(revision.contentPlain(), replacements),
                                revision.folderKey(),
                                revision.parentKey(),
                                revision.sortOrder(),
                                revision.pinned(),
                                revision.createdAt()))
                        .toList(),
                snapshot.shares(),
                snapshot.conversations(),
                snapshot.messages().stream()
                        .map(message -> new DemoWorkspaceSnapshot.MessageItem(
                                message.conversationKey(),
                                message.role(),
                                replace(message.content(), replacements),
                                message.status(),
                                message.toolName(),
                                replace(message.metadataJson(), replacements),
                                message.createdAt(),
                                message.updatedAt()))
                        .toList());
    }

    private String replace(String text, Map<String, String> replacements) {
        if (text == null || text.isEmpty()) return text;
        for (var entry : replacements.entrySet()) text = text.replace(entry.getKey(), entry.getValue());
        return text;
    }

    public record PreparedWorkspace(DemoWorkspaceSnapshot snapshot, Map<String, String> imageReplacements) {}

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
}
