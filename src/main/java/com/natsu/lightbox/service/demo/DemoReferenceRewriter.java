package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class DemoReferenceRewriter {

    private static final Pattern NOTE_LINK = Pattern.compile("(?<![A-Za-z0-9:/])(/notes/)(\\d+)");
    private static final Pattern IMAGE_OBJECT = Pattern.compile("((?:/api/public/files/)?note-images/)(\\d+)(/)");
    private static final Set<String> NOTE_ID_FIELDS = Set.of("noteId", "note_id");
    private static final Set<String> LEGACY_FOLDER_FIELDS = Set.of("folderId", "folder_id");

    private final ObjectMapper objectMapper;

    public DemoReferenceRewriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String rewriteMarkdown(String content, Map<String, Long> noteIds) {
        return rewriteMarkdown(content, noteIds, null);
    }

    public String rewriteMarkdown(String content, Map<String, Long> noteIds, Long targetUserId) {
        if (content == null || content.isEmpty()) {
            return content;
        }
        String rewritten = content;
        if (noteIds != null && !noteIds.isEmpty()) {
            Map<Long, Long> ids = numericIds(noteIds, "note-");
            Matcher matcher = NOTE_LINK.matcher(rewritten);
            StringBuffer buffer = new StringBuffer();
            while (matcher.find()) {
                Long replacement = ids.get(Long.valueOf(matcher.group(2)));
                if (replacement == null) {
                    matcher.appendReplacement(buffer, Matcher.quoteReplacement(matcher.group()));
                } else {
                    matcher.appendReplacement(buffer, Matcher.quoteReplacement(matcher.group(1) + replacement));
                }
            }
            matcher.appendTail(buffer);
            rewritten = buffer.toString();
        }
        if (targetUserId != null) {
            Matcher matcher = IMAGE_OBJECT.matcher(rewritten);
            StringBuffer buffer = new StringBuffer();
            while (matcher.find()) {
                matcher.appendReplacement(
                        buffer, Matcher.quoteReplacement(matcher.group(1) + targetUserId + matcher.group(3)));
            }
            matcher.appendTail(buffer);
            rewritten = buffer.toString();
        }
        return rewritten;
    }

    public String rewriteMetadata(String metadataJson, Map<String, Long> noteIds) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return metadataJson;
        }
        try {
            JsonNode root = objectMapper.readTree(metadataJson);
            rewriteNode(root, numericIds(noteIds, "note-"));
            return objectMapper.writeValueAsString(root);
        } catch (JsonProcessingException ex) {
            return metadataJson;
        }
    }

    private void rewriteNode(JsonNode node, Map<Long, Long> noteIds) {
        if (node instanceof ObjectNode objectNode) {
            List<String> legacyFolders = new ArrayList<>();
            Iterator<Map.Entry<String, JsonNode>> fields =
                    objectNode.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                JsonNode value = field.getValue();
                if (value.isIntegralNumber() && NOTE_ID_FIELDS.contains(field.getKey())) {
                    Long replacement = noteIds.get(value.longValue());
                    if (replacement != null) {
                        objectNode.put(field.getKey(), replacement);
                    }
                } else {
                    if (LEGACY_FOLDER_FIELDS.contains(field.getKey())) {
                        legacyFolders.add(field.getKey());
                    }
                    rewriteNode(value, noteIds);
                }
            }
            // Folders no longer exist, so an old folder reference is meaningless.
            legacyFolders.forEach(objectNode::remove);
        } else if (node instanceof ArrayNode arrayNode) {
            arrayNode.forEach(child -> rewriteNode(child, noteIds));
        }
    }

    private Map<Long, Long> numericIds(Map<String, Long> logicalIds, String prefix) {
        Map<Long, Long> result = new HashMap<>();
        logicalIds.forEach((key, value) -> {
            if (key != null && key.startsWith(prefix)) {
                try {
                    result.put(Long.valueOf(key.substring(prefix.length())), value);
                } catch (NumberFormatException ignored) {
                }
            }
        });
        return result;
    }
}
