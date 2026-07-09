package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiSearchReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Core agent execution engine using Function Calling.
 *
 * <p>Execution loop (max 5 rounds):
 * <ol>
 *   <li>Send user message + tools definition to LLM</li>
 *   <li>If LLM returns tool_calls, execute each tool and send results back</li>
 *   <li>Repeat until LLM returns plain text answer or round limit reached</li>
 * </ol>
 */
@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final int MAX_ROUNDS = 5;
    private static final Duration SESSION_TTL = Duration.ofMinutes(30);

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

    /**
     * Execute agent loop with SSE event streaming.
     */
    public void execute(Long userId, String query, String sessionId, Consumer<AgentEvent> eventConsumer) {
        AgentSession session;
        if (StringUtils.hasText(sessionId)) {
            session = loadSession(sessionId);
            if (session != null) {
                session.touch();
            } else {
                sessionId = UUID.randomUUID().toString();
                session = new AgentSession(sessionId);
            }
        } else {
            sessionId = UUID.randomUUID().toString();
            session = new AgentSession(sessionId);
        }
        session.addMessage(AgentMessage.user(query));

        List<Map<String, Object>> tools = buildTools();

        try {
            eventConsumer.accept(AgentEvent.thinking("Thinking about your question..."));

            for (int round = 0; round < MAX_ROUNDS; round++) {
                String answer = aiClient.chatWithTools(session.getMessages(), tools);

                if (!StringUtils.hasText(answer)) {
                    eventConsumer.accept(AgentEvent.answer(
                            "I couldn't process your request. Please try again."));
                    return;
                }

                List<AgentToolCall> toolCalls = parseToolCalls(answer);
                if (toolCalls != null && !toolCalls.isEmpty()) {
                    for (AgentToolCall tc : toolCalls) {
                        eventConsumer.accept(AgentEvent.toolCall(tc.name(), tc.arguments()));
                        String result = executeTool(tc, userId);
                        tc = tc.withResult(result);
                        eventConsumer.accept(AgentEvent.toolResult(tc.name(), result));
                    }

                    session.addMessage(AgentMessage.assistantWithToolCalls(toolCalls));
                    for (AgentToolCall tc : toolCalls) {
                        session.addMessage(AgentMessage.tool(tc.id(), tc.name(), tc.result()));
                    }
                } else {
                    eventConsumer.accept(AgentEvent.answer(answer));
                    session.addMessage(AgentMessage.assistant(answer));
                    break;
                }
            }

            eventConsumer.accept(AgentEvent.sessionId(sessionId));
        } catch (Exception ex) {
            log.error("Agent execution failed for userId={}", userId, ex);
            eventConsumer.accept(AgentEvent.error("Agent execution failed: " + ex.getMessage()));
        } finally {
            saveSession(session);
        }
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

    private String executeTool(AgentToolCall toolCall, Long userId) {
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
                    Object noteIdObj = args.get("note_id");
                    Long noteId = noteIdObj instanceof Integer i
                            ? i.longValue() : (Long) noteIdObj;
                    var noteContent = noteSearchService.getNoteContentById(noteId);
                    if (noteContent.isEmpty()) {
                        return "Note not found with ID: " + noteId;
                    }
                    return "Note content: " + noteContent.get();
                }
                case "create_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");
                    Object folderIdObj = args.get("folder_id");
                    Long folderId = folderIdObj instanceof Integer i
                            ? i.longValue() : (Long) folderIdObj;

                    CreateNoteRequest req = new CreateNoteRequest();
                    req.setTitle(StringUtils.hasText(title) ? title : "Untitled");
                    req.setContentMd(StringUtils.hasText(content) ? content : "");
                    if (folderId != null) {
                        req.setFolderId(folderId);
                    }
                    Long noteId = noteService.createNote(req);
                    return "Note created successfully with ID: " + noteId + " and title: \"" + title + "\"";
                }
                case "update_note": {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> args = objectMapper.readValue(
                            toolCall.arguments(), Map.class);
                    Object noteIdObj = args.get("note_id");
                    Long noteId = noteIdObj instanceof Integer i
                            ? i.longValue() : (Long) noteIdObj;
                    String title = (String) args.get("title");
                    String content = (String) args.get("content");

                    UpdateNoteRequest req = new UpdateNoteRequest();
                    if (StringUtils.hasText(title)) {
                        req.setTitle(title);
                    }
                    if (StringUtils.hasText(content)) {
                        req.setContentMd(content);
                    }
                    noteService.updateNote(noteId, req);
                    return "Note " + noteId + " updated successfully.";
                }
                default:
                    return "Unknown tool: " + toolCall.name();
            }
        } catch (Exception ex) {
            log.warn("Tool execution failed: {}", toolCall.name(), ex);
            return "Tool execution error: " + ex.getMessage();
        }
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
                // Not a tool call response, treat as plain text
            }
        }
        return null;
    }

    private AgentSession loadSession(String sessionId) {
        try {
            String json = redisTemplate.opsForValue().get("agent:session:" + sessionId);
            if (StringUtils.hasText(json)) {
                return objectMapper.readValue(json, AgentSession.class);
            }
        } catch (Exception ex) {
            log.warn("Failed to load agent session {}", sessionId, ex);
        }
        return null;
    }

    private void saveSession(AgentSession session) {
        try {
            String json = objectMapper.writeValueAsString(session);
            redisTemplate.opsForValue().set(
                "agent:session:" + session.getSessionId(),
                json,
                SESSION_TTL
            );
        } catch (Exception ex) {
            log.warn("Failed to save agent session {}", session.getSessionId(), ex);
        }
    }
}
