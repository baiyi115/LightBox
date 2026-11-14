package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.mapper.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;

/** The only history API allowed to return a source excerpt; rechecks live ownership each time. */
@Service
public class AgentEvidenceService {
    private final AgentRunMapper runs;
    private final AgentConversationMapper conversations;
    private final AgentMessageMapper messages;
    private final NoteMapper notes;
    private final ObjectMapper json;

    public AgentEvidenceService(
            AgentRunMapper runs,
            AgentConversationMapper conversations,
            AgentMessageMapper messages,
            NoteMapper notes,
            ObjectMapper json) {
        this.runs = runs;
        this.conversations = conversations;
        this.messages = messages;
        this.notes = notes;
        this.json = json;
    }

    @org.springframework.scheduling.annotation.Scheduled(cron = "0 45 3 * * *")
    public void purgeExpiredSnapshots() {
        messages.deleteExpiredEvidence(Instant.now().toString());
    }

    public Map<String, Object> getCitation(Long userId, Long runId, String citationId) {
        var run = runs.selectById(runId);
        if (run == null || !Objects.equals(userId, run.getUserId())) throw notFound();
        var conversation = conversations.selectById(run.getConversationId());
        if (conversation == null || !Objects.equals(userId, conversation.getUserId())) throw notFound();
        var message = run.getAssistantMessageId() == null ? null : messages.selectById(run.getAssistantMessageId());
        if (message == null || !Objects.equals(message.getConversationId(), run.getConversationId())) throw notFound();
        try {
            var metadata = json.readTree(Objects.toString(message.getMetadataJson(), "{}"));
            for (var row : metadata.path("evidenceSnapshots")) {
                if (!citationId.equals(row.path("citationId").asText())
                        || row.path("runId").asLong() != runId) continue;
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("citationId", citationId);
                result.put("runId", runId);
                long noteId = row.path("noteId").asLong();
                result.put("noteId", noteId);
                var note = notes.selectById(noteId);
                if (note == null || !Objects.equals(userId, note.getUserId()) || note.getDeletedAt() != null) {
                    result.put("locatorStatus", "unavailable");
                    return result;
                }
                if (!Instant.parse(row.path("expiresAt").asText()).isAfter(Instant.now())) {
                    result.put("locatorStatus", "expired");
                    return result;
                }
                String excerpt = row.path("excerpt").asText();
                int start = row.path("startOffset").asInt(-1),
                        end = row.path("endOffset").asInt(-1);
                if (excerpt.length() > AgentEvidenceLedger.MAX_EXCERPT
                        || !AgentEvidenceLedger.sha256(excerpt)
                                .equals(row.path("excerptHash").asText())) {
                    result.put("locatorStatus", "unlocatable");
                    return result;
                }
                for (String key : List.of(
                        "title",
                        "sourceVersion",
                        "sourceUpdatedAt",
                        "contentHash",
                        "excerpt",
                        "excerptHash",
                        "startOffset",
                        "endOffset",
                        "headingPath",
                        "expiresAt")) {
                    if (row.hasNonNull(key)) result.put(key, json.convertValue(row.get(key), Object.class));
                }
                String source = Objects.toString(note.getContentMd(), "");
                boolean current = Objects.equals(
                                note.getVersion(),
                                !row.hasNonNull("sourceVersion")
                                        ? null
                                        : row.path("sourceVersion").asLong())
                        && AgentEvidenceLedger.sha256(source)
                                .equals(row.path("contentHash").asText());
                boolean locatable = start >= 0
                        && end >= start
                        && end <= source.length()
                        && source.substring(start, end).equals(excerpt);
                result.put("locatorStatus", current ? (locatable ? "current" : "unlocatable") : "stale");
                return result;
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw notFound();
        }
        throw notFound();
    }

    /** Message metadata exposes descriptors only, never persisted raw tool bodies or snapshots. */
    public static String publicMetadata(String raw, ObjectMapper json) {
        if (raw == null || raw.isBlank()) return raw;
        try {
            ObjectNode value = (ObjectNode) json.readTree(raw);
            value.remove("evidenceSnapshots");
            value.remove("checkpoint");
            for (var tool : value.path("tools"))
                if (tool instanceof ObjectNode object) {
                    object.put("input", "");
                    object.put("output", "");
                    object.put("summary", "工具步骤已记录");
                }
            var refs = json.createArrayNode();
            for (var ref : value.path("references")) {
                if (!ref.path("citationId").asText().matches("E[0-9]+_[0-9]+")) continue;
                ObjectNode safe = json.createObjectNode();
                for (String key : List.of("citationId", "runId", "noteId", "sourceVersion"))
                    if (ref.hasNonNull(key)) safe.set(key, ref.get(key));
                refs.add(safe);
            }
            value.set("references", refs);
            // Historical approval preview bodies have their own current authenticated snapshot endpoint.
            for (var action : value.path("actions"))
                if (action instanceof ObjectNode object) {
                    object.remove(List.of("baseContentMd", "contentMd", "contentPreview"));
                }
            return json.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
        }
    }

    private BusinessException notFound() {
        return new BusinessException(ResultCode.NOT_FOUND, "Agent evidence not found");
    }
}
