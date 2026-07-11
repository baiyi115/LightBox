package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.service.FolderService;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final int MAX_ROUNDS = 5;
    private static final int SEARCH_CONTENT_NOTE_LIMIT = 3;
    private static final int SEARCH_CONTENT_CHAR_LIMIT = 2000;
    private static final int MIN_REQUEST_TOKEN_BUDGET = 12000;
    private static final int TOOL_SCHEMA_TOKEN_RESERVE = 1200;
    private static final java.time.Duration ACTION_TTL = java.time.Duration.ofMinutes(10);
    private static final DefaultRedisScript<String> CLAIM_ACTION_SCRIPT = new DefaultRedisScript<>("""
        local value = redis.call('GET', KEYS[1])
        if value then
            redis.call('DEL', KEYS[1])
        end
        return value
        """, String.class);
    private static final String SYSTEM_PROMPT = """
        You are the controlled AI assistant for the user's LightBox notes.
        Use tools to inspect the user's notes and folders instead of inventing their contents or IDs.
        When the user names a folder but does not provide its ID, call list_folders before create_note.
        When answering from note search results or note content, cite the supporting note with its exact ID in
        square brackets, for example [123]. Do not use result positions such as [1] unless 1 is the actual note ID.
        Create and update actions require user approval; never claim they completed before approval.
        When the user asks to create or modify a note, you MUST call create_note or update_note to prepare the
        confirmation card. Calling these tools does not write data immediately. Do not ask for confirmation only in prose.
        """;

    private final AiClient aiClient;
    private final NoteSearchService noteSearchService;
    private final NoteService noteService;
    private final FolderService folderService;
    private final AgentConversationService conversationService;
    private final AiProperties aiProperties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<Long, AtomicBoolean> activeConversationRuns = new ConcurrentHashMap<>();

    public AgentService(AiClient aiClient,
                        NoteSearchService noteSearchService,
                        NoteService noteService,
                        FolderService folderService,
                        AgentConversationService conversationService,
                        AiProperties aiProperties,
                        StringRedisTemplate redisTemplate,
                        ObjectMapper objectMapper) {
        this.aiClient = aiClient;
        this.noteSearchService = noteSearchService;
        this.noteService = noteService;
        this.folderService = folderService;
        this.conversationService = conversationService;
        this.aiProperties = aiProperties;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void execute(Long userId,
                        String query,
                        Long conversationId,
                        String legacySessionId,
                        Long currentNoteId,
                        Consumer<AgentEvent> eventConsumer) {
        AgentConversationEntity conversation = conversationService.resolveConversation(
            userId, conversationId, legacySessionId, query);
        AtomicBoolean conversationRunning = activeConversationRuns.computeIfAbsent(
            conversation.getId(), ignored -> new AtomicBoolean());
        if (!conversationRunning.compareAndSet(false, true)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "This conversation is already generating a response");
        }
        try {
        List<AgentMessage> history = conversationService.loadModelContext(userId, conversation.getId());
        AgentConversationService.AgentTurn turn = conversationService.beginTurn(
            userId, conversation.getId(), query);
        AgentRunMetadata runMetadata = new AgentRunMetadata();

        List<AgentMessage> turnMessages = new ArrayList<>();
        turnMessages.add(AgentMessage.system(SYSTEM_PROMPT));
        turnMessages.addAll(history);
        AgentMessage userMessage = AgentMessage.user(query);
        AgentMessage contextMessage = currentNoteContext(currentNoteId);
        if (contextMessage != null) {
            turnMessages.add(contextMessage);
        }
        turnMessages.add(userMessage);

        List<Map<String, Object>> tools = buildTools();

        try {
            eventConsumer.accept(AgentEvent.conversationId(conversation.getId()));
            eventConsumer.accept(AgentEvent.sessionId(String.valueOf(conversation.getId())));
            eventConsumer.accept(AgentEvent.thinking("Thinking about your question..."));
            boolean answered = false;

            for (int round = 0; round < MAX_ROUNDS; round++) {
                List<AgentMessage> requestMessages = fitRequestBudget(
                    turnMessages, userMessage, contextMessage);
                String answer = aiClient.chatStream(requestMessages, tools, chunk -> {
                    if (!StringUtils.hasText(chunk)) {
                        return;
                    }
                    eventConsumer.accept(AgentEvent.answerDelta(chunk));
                });

                if (!StringUtils.hasText(answer)) {
                    String fallback = "I couldn't process your request. Please try again.";
                    eventConsumer.accept(AgentEvent.answer(fallback));
                    conversationService.failAssistant(
                        turn.assistantMessageId(), fallback, metadataJson(runMetadata));
                    return;
                }

                List<AgentToolCall> toolCalls = parseToolCalls(answer);
                if (toolCalls != null && !toolCalls.isEmpty()) {
                    List<AgentToolCall> completedToolCalls = new ArrayList<>(toolCalls.size());
                    for (AgentToolCall tc : toolCalls) {
                        eventConsumer.accept(AgentEvent.toolCall(tc.id(), tc.name(), tc.arguments()));
                        String result = executeTool(tc, userId, eventConsumer, runMetadata, turn);
                        result = limitToTokenBudget(result, maxToolResultTokens());
                        AgentToolCall completedToolCall = tc.withResult(result);
                        completedToolCalls.add(completedToolCall);
                        runMetadata.addToolStep(
                            completedToolCall.id(), completedToolCall.name(), completedToolCall.arguments(), result);
                        eventConsumer.accept(AgentEvent.toolResult(
                            completedToolCall.id(), completedToolCall.name(), result));
                    }
                    toolCalls = completedToolCalls;

                    turnMessages.add(AgentMessage.assistantWithToolCalls(toolCalls));
                    for (AgentToolCall tc : toolCalls) {
                        AgentMessage toolMessage = AgentMessage.tool(tc.id(), tc.name(), tc.result());
                        turnMessages.add(toolMessage);
                    }
                } else {
                    eventConsumer.accept(AgentEvent.answer(answer));
                    conversationService.completeAssistant(
                        turn.assistantMessageId(), answer, metadataJson(runMetadata));
                    answered = true;
                    break;
                }
            }

            if (!answered) {
                String message = "Agent reached the maximum tool-call rounds. Please narrow the request and try again.";
                conversationService.failAssistant(turn.assistantMessageId(), message, metadataJson(runMetadata));
                eventConsumer.accept(AgentEvent.error(message));
            }
        } catch (CancellationException ex) {
            conversationService.cancelAssistant(
                turn.assistantMessageId(), "Generation stopped.", metadataJson(runMetadata));
            throw ex;
        } catch (Exception ex) {
            log.error("Agent execution failed for userId={}", userId, ex);
            String message = "Agent execution failed: " + ex.getMessage();
            conversationService.failAssistant(turn.assistantMessageId(), message, metadataJson(runMetadata));
            eventConsumer.accept(AgentEvent.error(message));
        }
        } finally {
            activeConversationRuns.remove(conversation.getId(), conversationRunning);
        }
    }

    public void execute(Long userId, String query, String sessionId, Long currentNoteId, Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, null, sessionId, currentNoteId, eventConsumer);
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
                "name", "list_folders",
                "description", "List the user's folders with IDs and full paths. Use this before creating a note in a named folder.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of()
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "create_note",
                "description", "Prepare a pending create-note action and show a confirmation card. This tool does not modify data until the user approves the card. Call it instead of asking for confirmation in prose.",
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
                "description", "Prepare a pending note update and show a confirmation card. This tool does not modify data until the user approves the card. Always read the note first and call this tool instead of asking for confirmation in prose.",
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
        AgentPendingAction action = claimPendingAction(userId, actionId);
        if (action == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent action expired or not found");
        }

        Long noteId;
        try {
            noteId = switch (action.getType()) {
                case "create_note" -> approveCreateNote(action);
                case "update_note" -> approveUpdateNote(action);
                default -> throw new BusinessException(ResultCode.BAD_REQUEST, "Unsupported agent action");
            };
        } catch (RuntimeException ex) {
            restorePendingAction(action);
            throw ex;
        }
        resolvePersistedAction(userId, action, "approved");
        return AgentActionApproveResponse.builder()
            .actionId(actionId)
            .type(action.getType())
            .noteId(noteId)
            .build();
    }

    public void rejectAction(Long userId, String actionId) {
        AgentPendingAction action = claimPendingAction(userId, actionId);
        if (action != null) {
            resolvePersistedAction(userId, action, "rejected");
        }
    }

    private String executeTool(AgentToolCall toolCall,
                               Long userId,
                               Consumer<AgentEvent> eventConsumer,
                               AgentRunMetadata runMetadata,
                               AgentConversationService.AgentTurn turn) {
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
                    AgentPendingAction action = pendingAction(
                        userId, turn, toolCall.id(), "create_note", null, folderId, title, content);
                    savePendingAction(action);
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
                        userId, turn, toolCall.id(), "update_note", noteId, null, title, content);
                    savePendingAction(action);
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

    private AgentPendingAction pendingAction(Long userId,
                                             AgentConversationService.AgentTurn turn,
                                             String toolCallId,
                                             String type,
                                             Long noteId,
                                             Long folderId,
                                             String title,
                                             String content) {
        return AgentPendingAction.builder()
            .actionId(UUID.randomUUID().toString())
            .toolCallId(toolCallId)
            .userId(userId)
            .type(type)
            .conversationId(turn.conversationId())
            .assistantMessageId(turn.assistantMessageId())
            .noteId(noteId)
            .folderId(folderId)
            .title("create_note".equals(type) && !StringUtils.hasText(title) ? "Untitled" : title)
            .contentMd("create_note".equals(type) && content == null ? "" : content)
            .expiresAt(System.currentTimeMillis() + ACTION_TTL.toMillis())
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

    private void appendNoteContent(StringBuilder sb, Long noteId) {
        try {
            NoteDetailResponse note = noteService.getNoteDetail(noteId);
            sb.append("Content:");
            sb.append(System.lineSeparator());
            sb.append(limitText(note.getContentMd(), SEARCH_CONTENT_CHAR_LIMIT));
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

    private String limitContext(String content) {
        return limitText(content, 2500);
    }

    private String limitText(String content, int maxLength) {
        if (!StringUtils.hasText(content)) {
            return "";
        }
        String trimmed = content.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) + "\n...[truncated]" : trimmed;
    }

    private List<AgentMessage> fitRequestBudget(List<AgentMessage> messages,
                                                AgentMessage currentUserMessage,
                                                AgentMessage currentNoteMessage) {
        int requestBudget = Math.max(MIN_REQUEST_TOKEN_BUDGET, contextConfig().getMaxRequestTokens());
        int messageBudget = Math.max(1024, requestBudget - TOOL_SCHEMA_TOKEN_RESERVE);
        List<MessageGroup> groups = groupMessages(messages);
        Set<Integer> selected = new HashSet<>();
        Set<AgentMessage> requiredMessages = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        requiredMessages.add(messages.get(0));
        requiredMessages.add(currentUserMessage);
        if (currentNoteMessage != null) {
            requiredMessages.add(currentNoteMessage);
        }

        int usedTokens = 0;
        for (int index = 0; index < groups.size(); index++) {
            MessageGroup group = groups.get(index);
            boolean required = group.messages().stream().anyMatch(requiredMessages::contains)
                || (index == groups.size() - 1 && group.toolExchange());
            if (required) {
                selected.add(index);
                usedTokens += estimateGroupTokens(group);
            }
        }

        for (int index = groups.size() - 1; index >= 0; index--) {
            if (selected.contains(index)) {
                continue;
            }
            int groupTokens = estimateGroupTokens(groups.get(index));
            if (usedTokens + groupTokens <= messageBudget) {
                selected.add(index);
                usedTokens += groupTokens;
            } else {
                break;
            }
        }

        List<AgentMessage> result = new ArrayList<>();
        for (int index = 0; index < groups.size(); index++) {
            if (selected.contains(index)) {
                result.addAll(groups.get(index).messages());
            }
        }
        if (estimateMessagesTokens(result) <= messageBudget) {
            return result;
        }
        List<AgentMessage> compacted = result.stream()
            .map(message -> compactMessage(message, currentUserMessage, currentNoteMessage))
            .toList();
        if (estimateMessagesTokens(compacted) > messageBudget) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Agent context exceeds the configured request budget");
        }
        return compacted;
    }

    private AgentMessage compactMessage(AgentMessage message,
                                        AgentMessage currentUserMessage,
                                        AgentMessage currentNoteMessage) {
        if (message.hasToolCalls()) {
            List<AgentToolCall> calls = message.getToolCalls().stream()
                .map(call -> AgentToolCall.request(
                    call.id(),
                    call.name(),
                    estimateTokens(call.arguments()) > 256 ? "{}" : call.arguments()))
                .toList();
            return AgentMessage.assistantWithToolCalls(calls);
        }
        if ("tool".equals(message.getRole())) {
            return AgentMessage.tool(
                message.getToolCallId(),
                message.getToolCallName(),
                limitToTokenBudget(message.getContent(), 768));
        }
        int contentBudget;
        if (message == currentUserMessage) {
            contentBudget = 3000;
        } else if (message == currentNoteMessage) {
            contentBudget = 1500;
        } else if ("system".equals(message.getRole())) {
            contentBudget = 512;
        } else {
            contentBudget = 512;
        }
        String content = limitToTokenBudget(message.getContent(), contentBudget);
        return "assistant".equals(message.getRole())
            ? AgentMessage.assistant(content)
            : "system".equals(message.getRole())
                ? AgentMessage.system(content)
                : AgentMessage.user(content);
    }

    private int estimateMessagesTokens(List<AgentMessage> messages) {
        return estimateGroupTokens(new MessageGroup(messages, false));
    }

    private List<MessageGroup> groupMessages(List<AgentMessage> messages) {
        List<MessageGroup> groups = new ArrayList<>();
        for (int index = 0; index < messages.size();) {
            AgentMessage message = messages.get(index);
            if (message.hasToolCalls()) {
                List<AgentMessage> exchange = new ArrayList<>();
                exchange.add(message);
                index++;
                while (index < messages.size() && "tool".equals(messages.get(index).getRole())) {
                    exchange.add(messages.get(index++));
                }
                groups.add(new MessageGroup(exchange, true));
            } else {
                groups.add(new MessageGroup(List.of(message), false));
                index++;
            }
        }
        return groups;
    }

    private int estimateGroupTokens(MessageGroup group) {
        int tokens = 0;
        for (AgentMessage message : group.messages()) {
            tokens += 4 + estimateTokens(message.getContent());
            if (message.getToolCallId() != null) {
                tokens += estimateTokens(message.getToolCallId()) + estimateTokens(message.getToolCallName());
            }
            if (message.getToolCalls() != null) {
                for (AgentToolCall toolCall : message.getToolCalls()) {
                    tokens += 8 + estimateTokens(toolCall.name()) + estimateTokens(toolCall.arguments());
                }
            }
        }
        return tokens;
    }

    private String limitToTokenBudget(String value, int tokenBudget) {
        int normalizedBudget = Math.max(128, tokenBudget);
        if (!StringUtils.hasText(value) || estimateTokens(value) <= normalizedBudget) {
            return value;
        }
        String suffix = "\n...[truncated]";
        int contentBudget = Math.max(1, normalizedBudget - estimateTokens(suffix));
        int low = 0;
        int high = value.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (estimateTokens(value.substring(0, middle)) <= contentBudget) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        if (low > 0 && low < value.length()
                && Character.isHighSurrogate(value.charAt(low - 1))
                && Character.isLowSurrogate(value.charAt(low))) {
            low--;
        }
        return value.substring(0, low) + suffix;
    }

    private int estimateTokens(String value) {
        if (!StringUtils.hasText(value)) {
            return 0;
        }
        int asciiCharacters = 0;
        int nonAsciiCharacters = 0;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            if (codePoint <= 0x7f) {
                asciiCharacters++;
            } else {
                nonAsciiCharacters++;
            }
            offset += Character.charCount(codePoint);
        }
        return ((asciiCharacters + 3) / 4) + nonAsciiCharacters;
    }

    private int maxToolResultTokens() {
        return Math.max(128, contextConfig().getMaxToolResultTokens());
    }

    private AiProperties.Context contextConfig() {
        return aiProperties.getContext() == null ? new AiProperties.Context() : aiProperties.getContext();
    }

    private record MessageGroup(List<AgentMessage> messages, boolean toolExchange) {}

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
        req.setContentMd(action.getContentMd() != null ? action.getContentMd() : current.getContentMd());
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

    private AgentPendingAction claimPendingAction(Long userId, String actionId) {
        try {
            String json = redisTemplate.execute(
                CLAIM_ACTION_SCRIPT,
                List.of(actionKey(userId, actionId)));
            if (StringUtils.hasText(json)) {
                return objectMapper.readValue(json, AgentPendingAction.class);
            }
        } catch (Exception ex) {
            log.warn("Failed to claim agent action {}", actionId, ex);
        }
        return null;
    }

    private void restorePendingAction(AgentPendingAction action) {
        try {
            savePendingAction(action);
        } catch (Exception restoreError) {
            log.error("Failed to restore agent action {} after execution failure", action.getActionId(), restoreError);
        }
    }

    private void resolvePersistedAction(Long userId, AgentPendingAction action, String status) {
        if (action.getConversationId() == null || action.getAssistantMessageId() == null) {
            return;
        }
        try {
            conversationService.resolveAction(
                userId,
                action.getConversationId(),
                action.getAssistantMessageId(),
                action.getActionId(),
                status);
        } catch (Exception ex) {
            log.warn("Failed to update persisted agent action {}", action.getActionId(), ex);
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

    private String metadataJson(AgentRunMetadata metadata) {
        try {
            return objectMapper.writeValueAsString(metadata.asMap());
        } catch (Exception ex) {
            log.warn("Failed to serialize agent run metadata", ex);
            return null;
        }
    }

    private String actionKey(Long userId, String actionId) {
        return "agent:action:" + userId + ":" + actionId;
    }

    private static final class AgentRunMetadata {
        private final List<Map<String, Object>> tools = new ArrayList<>();
        private final List<AiSearchReference> references = new ArrayList<>();
        private final List<AgentActionRequestResponse> actions = new ArrayList<>();

        void addToolStep(String id, String name, String arguments, String result) {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("id", id);
            step.put("name", name);
            step.put("status", result != null && result.startsWith("Tool execution error") ? "failed" : "completed");
            step.put("summary", summarize(result));
            step.put("input", detail(arguments));
            step.put("output", detail(result));
            tools.add(step);
        }

        void addReferences(List<AiSearchReference> values) {
            for (AiSearchReference value : values) {
                if (references.stream().noneMatch(existing -> existing.noteId().equals(value.noteId()))) {
                    references.add(value);
                }
            }
        }

        void addAction(AgentActionRequestResponse action) {
            actions.add(action);
        }

        Map<String, Object> asMap() {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tools", tools);
            data.put("references", references);
            data.put("actions", actions);
            return data;
        }

        private static String summarize(String value) {
            if (value == null || value.isBlank()) {
                return "";
            }
            String normalized = value.replaceAll("\\s+", " ").trim();
            return normalized.length() > 240 ? normalized.substring(0, 240) + "…" : normalized;
        }

        private static String detail(String value) {
            if (value == null || value.isBlank()) {
                return "";
            }
            return value.length() > 1200 ? value.substring(0, 1200) + "..." : value;
        }
    }
}
