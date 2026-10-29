package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.FolderService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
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
    private static final int SEARCH_CONTENT_CHAR_LIMIT = 2000;

    private final NoteSearchService noteSearchService;
    private final NoteService noteService;
    private final FolderService folderService;
    private final AgentPendingActionStore pendingActionStore;
    private final AgentContextBudget contextBudget;
    private final ObjectMapper objectMapper;

    public AgentToolExecutor(NoteSearchService noteSearchService,
                             NoteService noteService,
                             FolderService folderService,
                             AgentPendingActionStore pendingActionStore,
                             AgentContextBudget contextBudget,
                             ObjectMapper objectMapper) {
        this.noteSearchService = noteSearchService;
        this.noteService = noteService;
        this.folderService = folderService;
        this.pendingActionStore = pendingActionStore;
        this.contextBudget = contextBudget;
        this.objectMapper = objectMapper;
    }

    public String executeTool(AgentToolCall toolCall,
                              Long userId,
                              Consumer<AgentEvent> eventConsumer,
                              AgentRunMetadata runMetadata,
                              AgentConversationService.AgentTurn turn) {
        return executeTool(toolCall, userId, eventConsumer, runMetadata, turn, null);
    }

    public String executeTool(AgentToolCall toolCall,
                              Long userId,
                              Consumer<AgentEvent> eventConsumer,
                              AgentRunMetadata runMetadata,
                              AgentConversationService.AgentTurn turn,
                              Long runId) {
        try {
            switch (toolCall.name()) {
                case "search_notes": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    String query = (String) args.get("query");
                    List<AiSearchReference> refs =
                            noteSearchService.searchNotes(query, userId);
                    if (refs.isEmpty()) {
                        return "No matching notes found.";
                    }
                    runMetadata.addReferences(refs);
                    eventConsumer.accept(AgentEvent.references(objectMapper.writeValueAsString(refs)));
                    StringBuilder sb = new StringBuilder();
                    sb.append("Found the following notes. Cite them with their exact [noteId]:");
                    sb.append(System.lineSeparator());
                    for (int i = 0; i < refs.size(); i++) {
                        AiSearchReference ref = refs.get(i);
                        sb.append(i + 1);
                        sb.append(". [");
                        sb.append(ref.noteId());
                        sb.append("] ");
                        sb.append(ref.title());
                        sb.append(System.lineSeparator());
                        if (StringUtils.hasText(ref.excerpt())) {
                            sb.append("Excerpt: ");
                            sb.append(ref.excerpt());
                            sb.append(System.lineSeparator());
                        }
                        if (i < SEARCH_CONTENT_NOTE_LIMIT) {
                            appendNoteContent(sb, ref.noteId());
                        }
                    }
                    return sb.toString();
                }
                case "list_folders": {
                    List<FolderTreeNodeResponse> folders = folderService.getFolderTree();
                    if (folders.isEmpty()) {
                        return "No folders found. Create the note without folder_id unless the user chooses another location.";
                    }
                    StringBuilder sb = new StringBuilder("User folders (use the ID as folder_id):");
                    sb.append(System.lineSeparator());
                    appendFolders(sb, folders, "");
                    return sb.toString();
                }
                case "get_note_content": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    Long noteId = readLong(args, "note_id");
                    NoteDetailResponse note = noteService.getFreshNoteDetail(noteId);
                    runMetadata.rememberNote(note);
                    return "Note version: " + note.getVersion() + "\nNote content: " + note.getContentMd();
                }
                case "create_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");
                    Long folderId = readLong(args, "folder_id");
                    AgentPendingAction action = pendingAction(
                        userId, turn, toolCall.id(), "create_note", null, folderId, title, content, runId);
                    pendingActionStore.save(action);
                    AgentActionRequestResponse actionResponse = AgentActionRequestResponse.from(action);
                    runMetadata.addAction(actionResponse);
                    eventConsumer.accept(AgentEvent.actionRequest(
                        toolCall.id(), action.getType(), objectMapper.writeValueAsString(actionResponse)));
                    return "Create note action is waiting for user confirmation. Do not say it is completed until the user approves it.";
                }
                case "update_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    Long noteId = readLong(args, "note_id");
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");
                    AgentPendingAction action = pendingAction(
                        userId, turn, toolCall.id(), "update_note", noteId, null, title, content, runId);
                    if ("update_note".equals(action.getType())) {
                        NoteDetailResponse baseline = runMetadata.readNote(action.getNoteId());
                        if (baseline == null || baseline.getVersion() == null) {
                            return "Tool execution error: read the note with get_note_content before proposing an update.";
                        }
                        action.setExpectedVersion(baseline.getVersion());
                        action.setBaseContentMd(baseline.getContentMd());
                    }
                    pendingActionStore.save(action);
                    AgentActionRequestResponse actionResponse = AgentActionRequestResponse.from(action);
                    runMetadata.addAction(actionResponse);
                    eventConsumer.accept(AgentEvent.actionRequest(
                        toolCall.id(), action.getType(), objectMapper.writeValueAsString(actionResponse)));
                    return "Update note action is waiting for user confirmation. Do not say it is completed until the user approves it.";
                }
                default:
                    return "Unknown tool: " + toolCall.name();
            }
        } catch (Exception ex) {
            log.warn("Tool execution failed: {}", toolCall.name(), ex);
            return "Tool execution error: " + ex.getMessage();
        }
    }

    public Long approveCreateNote(AgentPendingAction action) {
        CreateNoteRequest req = new CreateNoteRequest();
        req.setTitle(action.getTitle());
        req.setContentMd(action.getContentMd());
        req.setFolderId(action.getFolderId());
        return noteService.createNote(req);
    }

    public Long approveUpdateNote(AgentPendingAction action) {
        // Read current metadata, but bind the write to the version the model saw.
        // A later edit must require a new proposal instead of silently overwriting it.
        NoteDetailResponse current = noteService.getFreshNoteDetail(action.getNoteId());
        UpdateNoteRequest req = new UpdateNoteRequest();
        req.setTitle(StringUtils.hasText(action.getTitle()) ? action.getTitle() : current.getTitle());
        req.setContentMd(action.getContentMd() != null ? action.getContentMd() : current.getContentMd());
        req.setFolderId(current.getFolderId());
        req.setParentId(current.getParentId());
        req.setSortOrder(current.getSortOrder());
        req.setPinned(current.getPinned());
        req.setTagIds(current.getTags() == null ? List.of()
            : current.getTags().stream().map(TagResponse::getId).toList());
        if (action.getExpectedVersion() == null || !action.getExpectedVersion().equals(current.getVersion())) {
            throw new com.natsu.lightbox.common.exception.BusinessException(
                com.natsu.lightbox.common.ResultCode.CONFLICT, "笔记已修改，请重新读取笔记并生成提议");
        }
        req.setExpectedVersion(action.getExpectedVersion());
        noteService.updateNote(action.getNoteId(), req);
        return action.getNoteId();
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

    private AgentPendingAction pendingAction(Long userId,
                                             AgentConversationService.AgentTurn turn,
                                             String toolCallId,
                                             String type,
                                             Long noteId,
                                             Long folderId,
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
            .folderId(folderId)
            .title("create_note".equals(type) && !StringUtils.hasText(title) ? "Untitled" : title)
            .contentMd("create_note".equals(type) && content == null ? "" : content)
            .expiresAt(System.currentTimeMillis() + AgentPendingActionStore.ACTION_TTL.toMillis())
            .build();
    }

    private void appendNoteContent(StringBuilder sb, Long noteId) {
        try {
            NoteDetailResponse note = noteService.getFreshNoteDetail(noteId);
            sb.append("Content:");
            sb.append(System.lineSeparator());
            sb.append(contextBudget.limitText(note.getContentMd(), SEARCH_CONTENT_CHAR_LIMIT));
            sb.append(System.lineSeparator());
        } catch (Exception ex) {
            log.warn("Failed to load searched note content noteId={}", noteId, ex);
        }
    }

    private void appendFolders(StringBuilder sb, List<FolderTreeNodeResponse> folders, String parentPath) {
        for (FolderTreeNodeResponse folder : folders) {
            String path = parentPath.isEmpty() ? folder.getName() : parentPath + " / " + folder.getName();
            sb.append("- [");
            sb.append(folder.getId());
            sb.append("] ");
            sb.append(path);
            sb.append(System.lineSeparator());
            appendFolders(sb, folder.getChildren(), path);
        }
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
