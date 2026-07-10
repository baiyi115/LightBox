package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final int MAX_ROUNDS = 5;
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);
    private static final Duration ACTION_TTL = Duration.ofMinutes(10);

    private final AiClient aiClient;
    private final NoteSearchService noteSearchService;
    private final NoteService noteService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public AgentService(AiClient aiClient,
                        NoteSearchService noteSearchService,
                        NoteService noteService,
                        StringRedisTemplate redisTemplate,
                        ObjectMapper objectMapper) {
        this.aiClient = aiClient;
        this.noteSearchService = noteSearchService;
        this.noteService = noteService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void execute(Long userId, String query, String sessionId, Long currentNoteId, Consumer<AgentEvent> eventConsumer) {
        AgentSession session;
        if (StringUtils.hasText(sessionId)) {
            session = loadSession(userId, sessionId);
            if (session != null) {
                session.touch();
            } else {
                session = new AgentSession(sessionId);
            }
        } else {
            sessionId = UUID.randomUUID().toString();
            session = new AgentSession(sessionId);
        }
        List<AgentMessage> turnMessages = new ArrayList<>(session.getMessages());
        AgentMessage userMessage = AgentMessage.user(query);
        AgentMessage contextMessage = currentNoteContext(currentNoteId);
        if (contextMessage != null) {
            turnMessages.add(contextMessage);
        }
        turnMessages.add(userMessage);
        boolean userMessageSaved = false;

        List<Map<String, Object>> tools = buildTools();

        try {
            eventConsumer.accept(AgentEvent.thinking("Thinking about your question..."));
            boolean answered = false;

            for (int round = 0; round < MAX_ROUNDS; round++) {
                String answer = aiClient.chatWithTools(turnMessages, tools);

                if (!StringUtils.hasText(answer)) {
                    eventConsumer.accept(AgentEvent.answer(
                            "I couldn't process your request. Please try again."));
                    return;
                }

                List<AgentToolCall> toolCalls = parseToolCalls(answer);
                if (toolCalls != null && !toolCalls.isEmpty()) {
                    for (AgentToolCall tc : toolCalls) {
                        eventConsumer.accept(AgentEvent.toolCall(tc.name(), tc.arguments()));
                        String result = executeTool(tc, userId, eventConsumer);
                        tc = tc.withResult(result);
                        eventConsumer.accept(AgentEvent.toolResult(tc.name(), result));
                    }

                    turnMessages.add(AgentMessage.assistantWithToolCalls(toolCalls));
                    if (!userMessageSaved) {
                        session.addMessage(userMessage);
                        userMessageSaved = true;
                    }
                    session.addMessage(AgentMessage.assistantWithToolCalls(toolCalls));
                    for (AgentToolCall tc : toolCalls) {
                        AgentMessage toolMessage = AgentMessage.tool(tc.id(), tc.name(), tc.result());
                        turnMessages.add(toolMessage);
                        session.addMessage(toolMessage);
                    }
                } else {
                    eventConsumer.accept(AgentEvent.answer(answer));
                    if (!userMessageSaved) {
                        session.addMessage(userMessage);
                    }
                    session.addMessage(AgentMessage.assistant(answer));
                    answered = true;
                    break;
                }
            }

            if (!answered) {
                eventConsumer.accept(AgentEvent.error(
                    "Agent reached the maximum tool-call rounds. Please narrow the request and try again."));
            }

            eventConsumer.accept(AgentEvent.sessionId(sessionId));
        } catch (CancellationException ex) {
            throw ex;
        } catch (Exception ex) {
            log.error("Agent execution failed for userId={}", userId, ex);
            eventConsumer.accept(AgentEvent.error("Agent execution failed: " + ex.getMessage()));
        } finally {
            saveSession(userId, session);
        }
    }

    public void execute(Long userId, String query, String sessionId, Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, sessionId, null, eventConsumer);
    }

    private List<Map<String, Object>> buildTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "search_notes",
                "description", "Search the user's notes by keyword. Returns matching notes with IDs and titles.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "query", Map.of("type", "string", "description", "Search keywords")
                    ),
                    "required", List.of("query")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "get_note_content",
                "description", "Get the full content of a note by its ID. Use this before editing a note.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "note_id", Map.of("type", "integer", "description", "The note ID")
                    ),
                    "required", List.of("note_id")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "create_note",
                "description", "Create a new note with the given title and content. Returns the new note ID.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "title", Map.of("type", "string", "description", "Note title"),
                        "content", Map.of("type", "string", "description", "Note content in Markdown format"),
                        "folder_id", Map.of("type", "integer", "description", "Optional parent folder ID")
                    ),
                    "required", List.of("title", "content")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "update_note",
                "description", "Update an existing note's title and/or content. Always read the note first with get_note_content.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "note_id", Map.of("type", "integer", "description", "The note ID to update"),
                        "title", Map.of("type", "string", "description", "New note title"),
                        "content", Map.of("type", "string", "description", "New note content in Markdown format")
                    ),
                    "required", List.of("note_id")
                )
            )
        ));

        return tools;
    }

    public AgentActionApproveResponse approveAction(Long userId, String actionId) {
        AgentPendingAction action = loadPendingAction(userId, actionId);
        if (action == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent action expired or not found");
        }

        Long noteId = switch (action.getType()) {
            case "create_note" -> approveCreateNote(action);
            case "update_note" -> approveUpdateNote(action);
            default -> throw new BusinessException(ResultCode.BAD_REQUEST, "Unsupported agent action");
        };
        redisTemplate.delete(actionKey(userId, actionId));
        return AgentActionApproveResponse.builder()
            .actionId(actionId)
            .type(action.getType())
            .noteId(noteId)
            .build();
    }

    public void rejectAction(Long userId, String actionId) {
        redisTemplate.delete(actionKey(userId, actionId));
    }

    private String executeTool(AgentToolCall toolCall, Long userId, Consumer<AgentEvent> eventConsumer) {
        try {
            switch (toolCall.name()) {
                case "search_notes": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    String query = (String) args.get("query");
                    List<AiSearchReference> refs =
                            noteSearchService.aiSemanticSearch(query, userId);
                    if (refs.isEmpty()) {
                        return "No matching notes found.";
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("Found the following notes:");
                    sb.append(System.lineSeparator());
                    for (int i = 0; i < refs.size(); i++) {
                        AiSearchReference ref = refs.get(i);
                        sb.append(i + 1);
                        sb.append(". [");
                        sb.append(ref.noteId());
                        sb.append("] ");
                        sb.append(ref.title());
                        sb.append(System.lineSeparator());
                    }
                    return sb.toString();
                }
                case "get_note_content": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    Long noteId = readLong(args, "note_id");
                    NoteDetailResponse note = noteService.getNoteDetail(noteId);
                    return "Note content: " + note.getContentMd();
                }
                case "create_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");
                    Long folderId = readLong(args, "folder_id");
                    AgentPendingAction action = pendingAction(userId, "create_note", null, folderId, title, content);
                    savePendingAction(action);
                    eventConsumer.accept(AgentEvent.actionRequest(
                        action.getType(), objectMapper.writeValueAsString(AgentActionRequestResponse.from(action))));
                    return "Create note action is waiting for user confirmation. Do not say it is completed until the user approves it.";
                }
                case "update_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    Long noteId = readLong(args, "note_id");
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");
                    AgentPendingAction action = pendingAction(userId, "update_note", noteId, null, title, content);
                    savePendingAction(action);
                    eventConsumer.accept(AgentEvent.actionRequest(
                        action.getType(), objectMapper.writeValueAsString(AgentActionRequestResponse.from(action))));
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

    private AgentPendingAction pendingAction(Long userId,
                                             String type,
                                             Long noteId,
                                             Long folderId,
                                             String title,
                                             String content) {
        return AgentPendingAction.builder()
            .actionId(UUID.randomUUID().toString())
            .userId(userId)
            .type(type)
            .noteId(noteId)
            .folderId(folderId)
            .title("create_note".equals(type) && !StringUtils.hasText(title) ? "Untitled" : title)
            .contentMd("create_note".equals(type) && content == null ? "" : content)
            .build();
    }

    private AgentMessage currentNoteContext(Long noteId) {
        if (noteId == null) {
            return null;
        }
        try {
            NoteDetailResponse note = noteService.getNoteDetail(noteId);
            return AgentMessage.user("Current note context:\n"
                + "note_id: " + note.getId() + "\n"
                + "title: " + note.getTitle() + "\n"
                + "content_md:\n" + limitContext(note.getContentMd()));
        } catch (Exception ex) {
            log.warn("Failed to load current note context noteId={}", noteId, ex);
            return null;
        }
    }

    private String limitContext(String content) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String trimmed = content.trim();
        return trimmed.length() > 6000 ? trimmed.substring(0, 6000) + "\n...[truncated]" : trimmed;
    }

    private Long approveCreateNote(AgentPendingAction action) {
        CreateNoteRequest req = new CreateNoteRequest();
        req.setTitle(action.getTitle());
        req.setContentMd(action.getContentMd());
        req.setFolderId(action.getFolderId());
        return noteService.createNote(req);
    }

    private Long approveUpdateNote(AgentPendingAction action) {
        NoteDetailResponse current = noteService.getNoteDetail(action.getNoteId());
        UpdateNoteRequest req = new UpdateNoteRequest();
        req.setTitle(StringUtils.hasText(action.getTitle()) ? action.getTitle() : current.getTitle());
        req.setContentMd(StringUtils.hasText(action.getContentMd()) ? action.getContentMd() : current.getContentMd());
        req.setFolderId(current.getFolderId());
        req.setParentId(current.getParentId());
        req.setSortOrder(current.getSortOrder());
        req.setPinned(current.getPinned());
        req.setTagIds(current.getTags() == null ? List.of()
            : current.getTags().stream().map(TagResponse::getId).toList());
        noteService.updateNote(action.getNoteId(), req);
        return action.getNoteId();
    }

    private void savePendingAction(AgentPendingAction action) throws Exception {
        redisTemplate.opsForValue().set(
            actionKey(action.getUserId(), action.getActionId()),
            objectMapper.writeValueAsString(action),
            ACTION_TTL);
    }

    private AgentPendingAction loadPendingAction(Long userId, String actionId) {
        try {
            String json = redisTemplate.opsForValue().get(actionKey(userId, actionId));
            if (StringUtils.hasText(json)) {
                return objectMapper.readValue(json, AgentPendingAction.class);
            }
        } catch (Exception ex) {
            log.warn("Failed to load agent action {}", actionId, ex);
        }
        return null;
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

    private List<AgentToolCall> parseToolCalls(String rawResponse) {
        if (rawResponse.trim().startsWith("{")) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = objectMapper.readValue(rawResponse, Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> toolCallsList =
                        (List<Map<String, Object>>) map.get("tool_calls");
                if (toolCallsList != null) {
                    List<AgentToolCall> result = new ArrayList<>();
                    for (Map<String, Object> tc : toolCallsList) {
                        String id = (String) tc.getOrDefault(
                                "id", UUID.randomUUID().toString());
                        @SuppressWarnings("unchecked")
                        Map<String, Object> func = (Map<String, Object>) tc.get("function");
                        if (func != null) {
                            String name = (String) func.get("name");
                            String args = (String) func.getOrDefault("arguments", "{}");
                            result.add(AgentToolCall.request(id, name, args));
                        }
                    }
                    return result;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private AgentSession loadSession(Long userId, String sessionId) {
        try {
            String json = redisTemplate.opsForValue().get(sessionKey(userId, sessionId));
            if (StringUtils.hasText(json)) {
                return objectMapper.readValue(json, AgentSession.class);
            }
        } catch (Exception ex) {
            log.warn("Failed to load agent session {}", sessionId, ex);
        }
        return null;
    }

    private void saveSession(Long userId, AgentSession session) {
        try {
            String json = objectMapper.writeValueAsString(session);
            redisTemplate.opsForValue().set(
                sessionKey(userId, session.getSessionId()),
                json,
                SESSION_TTL
            );
        } catch (Exception ex) {
            log.warn("Failed to save agent session {}", session.getSessionId(), ex);
        }
    }

    private String sessionKey(Long userId, String sessionId) {
        return "agent:session:" + userId + ":" + sessionId;
    }

    private String actionKey(Long userId, String actionId) {
        return "agent:action:" + userId + ":" + actionId;
    }
}
