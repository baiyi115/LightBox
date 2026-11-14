package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
public class AgentToolExecutor {

    private static final Logger log = LoggerFactory.getLogger(AgentToolExecutor.class);
    private static final int SEARCH_CONTENT_NOTE_LIMIT = 3;
    private static final int SEARCH_CONTENT_CHAR_LIMIT = 800;
    private static final int SEARCH_EXCERPT_CHARS = 120;
    private static final int DEFAULT_SEARCH_LIMIT = 5;
    private static final int MAX_SEARCH_LIMIT = 20;

    private final NoteSearchService noteSearchService;
    private final NoteService noteService;
    private final AgentPendingActionService pendingActions;
    private final AgentContextBudget contextBudget;
    private final ObjectMapper objectMapper;
    private final AgentNoteBrowser noteBrowser;

    public AgentToolExecutor(
            NoteSearchService noteSearchService,
            NoteService noteService,
            AgentPendingActionService pendingActions,
            AgentContextBudget contextBudget,
            ObjectMapper objectMapper,
            AgentNoteBrowser noteBrowser) {
        this.noteSearchService = noteSearchService;
        this.noteService = noteService;
        this.pendingActions = pendingActions;
        this.contextBudget = contextBudget;
        this.objectMapper = objectMapper;
        this.noteBrowser = noteBrowser;
    }

    public String executeTool(
            AgentToolCall toolCall,
            Long userId,
            Consumer<AgentEvent> eventConsumer,
            AgentRunMetadata runMetadata,
            AgentConversationService.AgentTurn turn) {
        return executeTool(toolCall, userId, eventConsumer, runMetadata, turn, null);
    }

    public String executeTool(
            AgentToolCall toolCall,
            Long userId,
            Consumer<AgentEvent> eventConsumer,
            AgentRunMetadata runMetadata,
            AgentConversationService.AgentTurn turn,
            Long runId) {
        try {
            if ("get_note_content".equals(toolCall.name())) {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                Long noteId = readLong(args, "note_id");
                if (noteId == null || noteId <= 0) throw new IllegalArgumentException("Invalid note_id");
                // Must precede exact-cache lookup as well as snapshot lookup.
                noteService.requireActiveNoteAccess(noteId);
            }
            String cacheKey = null;
            if (List.of("search_notes", "get_note_content", "list_notes").contains(toolCall.name())) {
                Object canonical = canonicalJson(objectMapper.readValue(toolCall.arguments(), Object.class));
                cacheKey = toolCall.name() + objectMapper.writeValueAsString(canonical);
                String cached = runMetadata.cachedRead(cacheKey);
                if (cached != null) {
                    requireEvidenceAccess(runMetadata);
                    return cached;
                }
            }
            String result = executeUncached(toolCall, userId, eventConsumer, runMetadata, turn, runId);
            if (cacheKey != null && !result.startsWith("Tool execution error")) runMetadata.cacheRead(cacheKey, result);
            return result;
        } catch (Exception ex) {
            log.warn("Tool execution failed: {}", toolCall.name(), ex);
            return "Tool execution error: " + ex.getMessage();
        }
    }

    private Object canonicalJson(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> sorted = new java.util.TreeMap<>();
            map.forEach((key, item) -> sorted.put(String.valueOf(key), canonicalJson(item)));
            return sorted;
        }
        if (value instanceof List<?> list)
            return list.stream().map(this::canonicalJson).toList();
        return value;
    }

    private String executeUncached(
            AgentToolCall toolCall,
            Long userId,
            Consumer<AgentEvent> eventConsumer,
            AgentRunMetadata runMetadata,
            AgentConversationService.AgentTurn turn,
            Long runId)
            throws Exception {
        switch (toolCall.name()) {
            case "search_notes": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                String query = (String) args.get("query");
                List<AiSearchReference> refs = noteSearchService.searchReferences(query, userId, readSearchLimit(args));
                if (refs.isEmpty()) {
                    return "No matching notes found.";
                }
                runMetadata.addReferences(refs);
                eventConsumer.accept(AgentEvent.references(objectMapper.writeValueAsString(refs)));
                return renderSearchResult(refs, runMetadata, toolCall.id());
            }
            case "get_note_content": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                Long noteId = readLong(args, "note_id");
                NoteDetailResponse note = runMetadata.readNote(noteId);
                if (note == null) {
                    note = noteService.getFreshNoteDetail(noteId);
                    note = runMetadata.rememberNote(note);
                }
                AiSearchReference ref = new AiSearchReference(note.getId(), note.getTitle(), "Read note content");
                runMetadata.addReferences(List.of(ref));
                eventConsumer.accept(AgentEvent.references(objectMapper.writeValueAsString(List.of(ref))));
                String page = renderEvidencePage(note, nonNegativeInt(args, "offset", 0), runMetadata);
                runMetadata.readPage(noteId, page, toolCall.id());
                return page;
            }
            case "read_notes_batch": {
                var requests = AgentNoteBatch.parse(objectMapper.readTree(toolCall.arguments()));
                var batch = AgentNoteBatch.read(
                        requests,
                        noteId -> {
                            // Recheck current ownership/deletion through the authenticated service even when
                            // this run already has a snapshot. Never return a stale snapshot on access failure.
                            NoteDetailResponse current = noteService.getFreshNoteDetail(noteId);
                            NoteDetailResponse snapshot = runMetadata.readNote(noteId);
                            return snapshot == null ? current : snapshot;
                        },
                        contextBudget,
                        objectMapper,
                        runMetadata);
                var refs = batch.references();
                if (!refs.isEmpty()) {
                    runMetadata.addReferences(refs);
                    eventConsumer.accept(AgentEvent.references(objectMapper.writeValueAsString(refs)));
                }
                batch.recordCoverage(runMetadata, toolCall.id());
                return batch.json();
            }
            case "list_notes": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                int limit = Math.min(50, Math.max(1, nonNegativeInt(args, "limit", 20)));
                AgentNoteBrowser.Page page = noteBrowser.list(
                        userId,
                        readLong(args, "parent_note_id"),
                        (String) args.get("title_contains"),
                        (String) args.get("date_from"),
                        (String) args.get("date_to"),
                        (String) args.get("cursor"),
                        limit);
                String result = renderListing(page);
                var rendered = objectMapper.readTree(result);
                List<Long> ids = new java.util.ArrayList<>();
                rendered.path("notes")
                        .forEach(item -> ids.add(item.path("note_id").asLong()));
                runMetadata.listed(
                        page.scope(),
                        ids,
                        rendered.path("has_more").asBoolean(),
                        rendered.path("next_cursor").asText("null"));
                return result;
            }
            case "save_task_progress": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                String progress = (String) args.get("progress");
                if (!StringUtils.hasText(progress) || contextBudget.estimateTokens(progress) > 1000) {
                    return "Tool execution error: progress must be nonempty and at most 1000 estimated tokens; compress it and retry.";
                }
                runMetadata.checkpoint(progress);
                return "Task checkpoint saved. Continue from the saved scope, source IDs, offsets and next steps.";
            }
            case "get_task_result": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                int step = nonNegativeInt(args, "step", -1);
                return AgentTextPage.render(
                        step == 0 ? runMetadata.stepDirectory() : runMetadata.toolResult(step),
                        nonNegativeInt(args, "offset", 0),
                        "Task step " + step,
                        contextBudget);
            }
            case "create_note": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                String title = (String) args.get("title");
                String content = (String) args.get("content");
                Long parentId = readLong(args, "parent_note_id");
                AgentPendingAction action = pendingAction(
                        userId, turn, toolCall.id(), "create_note", null, parentId, title, content, runId);
                pendingActions.save(action);
                AgentActionRequestResponse actionResponse = AgentActionRequestResponse.from(action);
                runMetadata.addAction(actionResponse);
                eventConsumer.accept(AgentEvent.actionRequest(
                        toolCall.id(), action.getType(), objectMapper.writeValueAsString(actionResponse)));
                return "Create note action is waiting for user confirmation. Do not say it is completed until the user approves it.";
            }
            case "update_note": {
                @SuppressWarnings("unchecked")
                Map<String, Object> args = objectMapper.readValue(toolCall.arguments(), Map.class);
                Long noteId = readLong(args, "note_id");
                String title = (String) args.get("title");
                String content = (String) args.get("content");
                AgentPendingAction action =
                        pendingAction(userId, turn, toolCall.id(), "update_note", noteId, null, title, content, runId);
                if ("update_note".equals(action.getType())) {
                    NoteDetailResponse baseline = runMetadata.readNote(action.getNoteId());
                    if (baseline == null || baseline.getVersion() == null) {
                        return "Tool execution error: read the note with get_note_content before proposing an update.";
                    }
                    action.setExpectedVersion(baseline.getVersion());
                    action.setBaseContentMd(baseline.getContentMd());
                }
                pendingActions.save(action);
                AgentActionRequestResponse actionResponse = AgentActionRequestResponse.from(action);
                runMetadata.addAction(actionResponse);
                eventConsumer.accept(AgentEvent.actionRequest(
                        toolCall.id(), action.getType(), objectMapper.writeValueAsString(actionResponse)));
                return "Update note action is waiting for user confirmation. Do not say it is completed until the user approves it.";
            }
            default:
                return "Unknown tool: " + toolCall.name();
        }
    }

    public Long approveCreateNote(AgentPendingAction action) {
        CreateNoteRequest req = new CreateNoteRequest();
        req.setTitle(action.getTitle());
        req.setContentMd(action.getContentMd());
        req.setParentId(action.getParentId());
        return noteService.createNote(req);
    }

    public Long approveUpdateNote(AgentPendingAction action) {
        // Read current metadata, but bind the write to the version the model saw.
        // A later edit must require a new proposal instead of silently overwriting it.
        NoteDetailResponse current = noteService.getFreshNoteDetail(action.getNoteId());
        UpdateNoteRequest req = new UpdateNoteRequest();
        req.setTitle(StringUtils.hasText(action.getTitle()) ? action.getTitle() : current.getTitle());
        req.setContentMd(action.getContentMd() != null ? action.getContentMd() : current.getContentMd());
        req.setParentId(current.getParentId());
        req.setSortOrder(current.getSortOrder());
        if (action.getExpectedVersion() == null || !action.getExpectedVersion().equals(current.getVersion())) {
            throw new com.natsu.lightbox.common.exception.BusinessException(
                    com.natsu.lightbox.common.ResultCode.CONFLICT, "笔记已修改，请重新读取笔记并生成提议");
        }
        req.setExpectedVersion(action.getExpectedVersion());
        noteService.updateNote(action.getNoteId(), req);
        return action.getNoteId();
    }

    private String renderEvidencePage(NoteDetailResponse note, int offset, AgentRunMetadata metadata) {
        String source = text(note.getContentMd());
        String page = AgentTextPage.render(
                source, offset, "Note [" + note.getId() + "] version=" + note.getVersion(), contextBudget);
        int end = offset
                + Math.min(
                        AgentEvidenceLedger.MAX_EXCERPT,
                        page.substring(page.indexOf("\nNote content: ") + 15).length());
        if (end > offset
                && end < source.length()
                && Character.isHighSurrogate(source.charAt(end - 1))
                && Character.isLowSurrogate(source.charAt(end))) end--;
        while (true) {
            String excerpt = source.substring(offset, end);
            String id = metadata.evidenceId(note, offset, excerpt);
            String result = "Note [" + note.getId() + "] version=" + note.getVersion()
                    + " offset=" + offset + " next_offset=" + (end < source.length() ? end : "null")
                    + " has_more=" + (end < source.length()) + " total_chars=" + source.length()
                    + (id == null ? "" : " [" + id + "]") + "\nNote content: " + excerpt;
            if (contextBudget.estimateTokens(result) <= contextBudget.maxToolResultTokens()) return result;
            if (end <= offset) throw new IllegalArgumentException("Tool budget too small for evidence page");
            end = Math.max(offset, end - 16);
            if (end > offset
                    && end < source.length()
                    && Character.isHighSurrogate(source.charAt(end - 1))
                    && Character.isLowSurrogate(source.charAt(end))) end--;
        }
    }

    public AgentMessage currentNoteContext(Long noteId, AgentRunMetadata metadata) {
        if (noteId == null) return null;
        try {
            NoteDetailResponse note = noteService.getFreshNoteDetail(noteId);
            metadata.rememberNote(note);
            String source = text(note.getContentMd());
            String excerpt = AgentEvidenceLedger.safePrefix(source, Math.min(2000, source.length()));
            String id = metadata.evidenceId(note, 0, excerpt);
            AgentMessage message = AgentMessage.user("Current note context: note_id: " + noteId
                    + " title: " + text(note.getTitle()) + " version=" + note.getVersion()
                    + (id == null ? "" : " [" + id + "]") + "\nNote content: " + excerpt);
            message.setToolCallName("current_note_evidence");
            return message;
        } catch (Exception ex) {
            return null;
        }
    }

    public void requireEvidenceAccess(AgentRunMetadata metadata) {
        for (Long id : metadata.sourceIds()) noteService.requireActiveNoteAccess(id);
    }

    public AgentMessage currentNoteContext(Long noteId) {
        if (noteId == null) {
            return null;
        }
        try {
            NoteDetailResponse note = noteService.getFreshNoteDetail(noteId);
            return AgentMessage.user("Current note context:\n"
                    + "note_id: " + note.getId() + "\n"
                    + "title: " + note.getTitle() + "\n"
                    + "content_md:\n" + contextBudget.limitContext(note.getContentMd()));
        } catch (Exception ex) {
            log.warn("Failed to load current note context noteId={}", noteId, ex);
            return null;
        }
    }

    private AgentPendingAction pendingAction(
            Long userId,
            AgentConversationService.AgentTurn turn,
            String toolCallId,
            String type,
            Long noteId,
            Long parentId,
            String title,
            String content,
            Long runId) {
        return AgentPendingAction.builder()
                .actionId(UUID.randomUUID().toString())
                .toolCallId(toolCallId)
                .userId(userId)
                .type(type)
                .conversationId(turn != null ? turn.conversationId() : null)
                .runId(runId)
                .assistantMessageId(turn != null ? turn.assistantMessageId() : null)
                .noteId(noteId)
                .parentId(parentId)
                .title("create_note".equals(type) && !StringUtils.hasText(title) ? "Untitled" : title)
                .contentMd("create_note".equals(type) && content == null ? "" : content)
                .expiresAt(System.currentTimeMillis() + AgentPendingActionService.ACTION_TTL.toMillis())
                .build();
    }

    private int nonNegativeInt(Map<String, Object> args, String name, int fallback) {
        Long value = readLong(args, name);
        if (value == null) return fallback;
        if (value < 0 || value > Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid " + name);
        return value.intValue();
    }

    private String renderListing(AgentNoteBrowser.Page page) throws Exception {
        List<Map<String, Object>> items = new java.util.ArrayList<>();
        String result = listingJson(items, page.hasMore(), null);
        for (int i = 0; i < page.notes().size(); i++) {
            var note = page.notes().get(i);
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("note_id", note.getId());
            item.put("title", contextBudget.limitToTokenBudget(text(note.getTitle()), 128));
            item.put("parent_note_id", note.getParentId());
            items.add(item);
            boolean more = i + 1 < page.notes().size() || page.hasMore();
            String candidate = listingJson(items, more, more ? noteBrowser.cursor(page, note) : null);
            if (contextBudget.estimateTokens(candidate) > contextBudget.maxToolResultTokens()) {
                items.remove(items.size() - 1);
                if (items.isEmpty())
                    throw new IllegalArgumentException(
                            "Tool budget too small for listing; narrow filters or increase tool budget");
                break;
            }
            result = candidate;
        }
        return result;
    }

    private String listingJson(List<Map<String, Object>> items, boolean more, String cursor) throws Exception {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put(
                "order",
                "title_desc_id_desc; dates refer only to YYYY-MM-DD title prefixes, not creation/update times");
        result.put("notes", items);
        result.put("returned_count", items.size());
        result.put("has_more", more);
        result.put("next_cursor", cursor);
        return objectMapper.writeValueAsString(result);
    }

    /** Keep the hit list ahead of body text so truncation does not hide later references. */
    private String renderSearchResult(List<AiSearchReference> refs, AgentRunMetadata metadata, String callId) {
        int budget = contextBudget.maxToolResultTokens();
        String nl = System.lineSeparator();
        StringBuilder sb = new StringBuilder();
        sb.append("Found ")
                .append(refs.size())
                .append(" notes. Candidate IDs are discovery leads, not evidence citations:")
                .append(nl);

        // Titles and excerpts fit first: a summary question is answerable from these alone.
        int listBudget = budget * 2 / 3;
        int listed = 0;
        for (AiSearchReference ref : refs) {
            String line = "[" + ref.noteId() + "] " + text(ref.title()) + " — " + excerptLine(ref.excerpt()) + nl;
            if (listed > 0 && contextBudget.estimateTokens(sb.toString() + line) > listBudget) {
                break;
            }
            sb.append(line);
            listed++;
        }

        if (listed < refs.size()) {
            sb.append("(")
                    .append(refs.size() - listed)
                    .append(" more matches not shown)")
                    .append(nl);
        }

        // Whatever is left goes to the full text of the listed hits.
        int withContent = 0;
        for (AiSearchReference ref : refs) {
            if (withContent >= Math.min(listed, SEARCH_CONTENT_NOTE_LIMIT)) {
                break;
            }
            NoteDetailResponse note;
            try {
                NoteDetailResponse fresh = noteService.getFreshNoteDetail(ref.noteId());
                note = metadata.readNote(ref.noteId());
                if (note == null) note = metadata.rememberNote(fresh);
            } catch (Exception ex) {
                continue;
            }
            if (note == null
                    || note.getContentMd() == null
                    || note.getContentMd().isEmpty()) continue;
            String source = note.getContentMd();
            int end = Math.min(source.length(), SEARCH_CONTENT_CHAR_LIMIT);
            if (end > 0 && end < source.length() && Character.isHighSurrogate(source.charAt(end - 1))) end--;
            String header = "Content [" + ref.noteId() + "] version=" + note.getVersion() + " offset=0:" + nl;
            int remaining = budget - contextBudget.estimateTokens(sb.toString() + header + nl);
            if (remaining < 128) break;
            String content = contextBudget.limitToTokenBudget(source.substring(0, end), remaining);
            int suffix = content.indexOf("\n...[truncated]");
            if (suffix >= 0) content = content.substring(0, suffix);
            int finalEnd = 0;
            while (finalEnd < content.length()
                    && finalEnd < source.length()
                    && content.charAt(finalEnd) == source.charAt(finalEnd)) finalEnd++;
            content = content.substring(0, finalEnd);
            String citation = metadata.evidenceId(note, 0, content);
            if (citation != null) header += "Evidence [" + citation + "]\nNote content: ";
            remaining = budget - contextBudget.estimateTokens(sb.toString() + header + nl);
            if (remaining < 128) break;
            content = contextBudget.limitToTokenBudget(content, remaining);
            int truncation = content.indexOf("\n...[truncated]");
            if (truncation >= 0) content = content.substring(0, truncation);
            if (contextBudget.estimateTokens(sb.toString() + header + content + nl) > budget) break;
            sb.append(header).append(content).append(nl);
            metadata.readRange(ref.noteId(), note.getVersion(), 0, content.length(), source.length(), callId);
            withContent++;
        }
        return contextBudget.limitToTokenBudget(sb.toString(), budget);
    }

    private String readNoteContent(Long noteId, int maxChars) {
        try {
            NoteDetailResponse note = noteService.getFreshNoteDetail(noteId);
            return contextBudget.limitText(note.getContentMd(), maxChars);
        } catch (Exception ex) {
            log.warn("Failed to load searched note content noteId={}", noteId, ex);
            return "";
        }
    }

    private int readSearchLimit(Map<String, Object> args) {
        try {
            Long limit = readLong(args, "limit");
            if (limit == null || limit <= 0) {
                return DEFAULT_SEARCH_LIMIT;
            }
            return (int) Math.min(limit, MAX_SEARCH_LIMIT);
        } catch (RuntimeException ex) {
            return DEFAULT_SEARCH_LIMIT;
        }
    }

    /** Excerpts are a single line so a hit never eats three lines of budget. */
    private static String excerptLine(String excerpt) {
        if (!StringUtils.hasText(excerpt)) {
            return "";
        }
        String oneLine = excerpt.replaceAll("\\s+", " ").trim();
        return oneLine.length() > SEARCH_EXCERPT_CHARS ? oneLine.substring(0, SEARCH_EXCERPT_CHARS) + "…" : oneLine;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private Long readLong(Map<String, Object> args, String name) {
        Object value = args.get(name);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && StringUtils.hasText(text)) {
            return Long.parseLong(text.trim());
        }
        throw new IllegalArgumentException("Invalid numeric argument: " + name);
    }
}
