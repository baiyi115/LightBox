package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final int MAX_ROUNDS = 5;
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
    private final AgentConversationService conversationService;
    private final AgentPendingActionService pendingActions;
    private final AgentToolExecutor toolExecutor;
    private final AgentContextBudget contextBudget;
    private final ObjectMapper objectMapper;
    private final AgentRunService agentRunService;

    public AgentService(AiClient aiClient,
                        AgentConversationService conversationService,
                        AgentPendingActionService pendingActions,
                        AgentToolExecutor toolExecutor,
                        AgentContextBudget contextBudget,
                        ObjectMapper objectMapper,
                        AgentRunService agentRunService) {
        this.aiClient = aiClient;
        this.conversationService = conversationService;
        this.pendingActions = pendingActions;
        this.toolExecutor = toolExecutor;
        this.contextBudget = contextBudget;
        this.objectMapper = objectMapper;
        this.agentRunService = agentRunService;
    }

    public void execute(Long userId,
                        String query,
                        Long conversationId,
                        String legacySessionId,
                        Long currentNoteId,
                        Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, conversationId, legacySessionId, currentNoteId, null, eventConsumer);
    }

    public void execute(Long userId,
                        String query,
                        Long conversationId,
                        String legacySessionId,
                        Long currentNoteId,
                        AtomicBoolean cancelled,
                        Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, conversationId, legacySessionId, currentNoteId, null, cancelled, eventConsumer);
    }

    /**
     * @param retry when non-null, regenerate an existing answer instead of adding a
     *              turn: the stored reply is replaced and the question is reused.
     */
    public void execute(Long userId,
                        String query,
                        Long conversationId,
                        String legacySessionId,
                        Long currentNoteId,
                        RetryRequest retry,
                        AtomicBoolean cancelled,
                        Consumer<AgentEvent> eventConsumer) {
        AgentConversationEntity conversation = conversationService.resolveConversation(
            userId, conversationId, legacySessionId, query);
        // The run row doubles as the per-conversation lock, so this also works across instances.
        AgentRunEntity run = agentRunService.createAndAcquireRun(
            userId, conversation.getId(), "CHAT", query, currentNoteId);
        Long runId = run.getId();
        Consumer<AgentEvent> recordingConsumer = event -> eventConsumer.accept(agentRunService.recordEvent(runId, event));

        try {
            if (retry != null) {
                // Regenerating: drop the previous reply before the history snapshot so
                // the model is not fed its own stale answer.
                conversationService.prepareRetry(userId, conversation.getId(), retry.assistantMessageId());
            }
            List<AgentMessage> history = conversationService.loadModelContext(userId, conversation.getId());
            AgentConversationService.AgentTurn turn = retry == null
                ? conversationService.beginTurn(userId, conversation.getId(), query)
                : conversationService.beginTurn(userId, conversation.getId(), query, true);
            AgentRunMetadata runMetadata = new AgentRunMetadata();

            List<AgentMessage> turnMessages = new ArrayList<>();
            turnMessages.add(AgentMessage.system(SYSTEM_PROMPT));
            turnMessages.addAll(history);
            AgentMessage userMessage = AgentMessage.user(query);
            AgentMessage contextMessage = toolExecutor.currentNoteContext(currentNoteId);
            if (contextMessage != null) {
                turnMessages.add(contextMessage);
            }
            turnMessages.add(userMessage);

            List<Map<String, Object>> tools = AgentToolCatalog.buildTools();

            try {
                recordingConsumer.accept(AgentEvent.conversationId(conversation.getId()));
                recordingConsumer.accept(AgentEvent.sessionId(String.valueOf(conversation.getId())));
                recordingConsumer.accept(AgentEvent.thinking("正在思考你的问题…"));
                boolean answered = false;

                for (int round = 0; round < MAX_ROUNDS; round++) {
                    ensureNotCancelled(cancelled);
                    List<AgentMessage> requestMessages = contextBudget.fitRequestBudget(
                        turnMessages, userMessage, contextMessage);
                    String answer = aiClient.chatStream(requestMessages, tools, chunk -> {
                        if (!StringUtils.hasText(chunk)) {
                            return;
                        }
                        if (cancelled != null && cancelled.get()) {
                            throw new CancellationException("Client disconnected");
                        }
                        recordingConsumer.accept(AgentEvent.answerDelta(chunk));
                    });

                    if (!StringUtils.hasText(answer)) {
                        String fallback = "这次没能生成回答，请重新提问试试。";
                        recordingConsumer.accept(AgentEvent.answer(fallback));
                        conversationService.failAssistant(
                            turn.assistantMessageId(), fallback, metadataJson(runMetadata));
                        agentRunService.transitionStatus(runId, AgentRunService.STATUS_FAILED, fallback);
                        return;
                    }

                    List<AgentToolCall> toolCalls = parseToolCalls(answer);
                    if (toolCalls != null && !toolCalls.isEmpty()) {
                        List<AgentToolCall> completedToolCalls = new ArrayList<>(toolCalls.size());
                        for (AgentToolCall tc : toolCalls) {
                            ensureNotCancelled(cancelled);
                            recordingConsumer.accept(AgentEvent.toolCall(tc.id(), tc.name(), tc.arguments()));
                            String result = toolExecutor.executeTool(tc, userId, recordingConsumer, runMetadata, turn, runId);
                            result = contextBudget.limitToTokenBudget(result, contextBudget.maxToolResultTokens());
                            AgentToolCall completedToolCall = tc.withResult(result);
                            completedToolCalls.add(completedToolCall);
                            runMetadata.addToolStep(
                                completedToolCall.id(), completedToolCall.name(), completedToolCall.arguments(), result);
                            recordingConsumer.accept(AgentEvent.toolResult(
                                completedToolCall.id(), completedToolCall.name(), result));
                        }
                        toolCalls = completedToolCalls;

                        turnMessages.add(AgentMessage.assistantWithToolCalls(toolCalls));
                        for (AgentToolCall tc : toolCalls) {
                            AgentMessage toolMessage = AgentMessage.tool(tc.id(), tc.name(), tc.result());
                            turnMessages.add(toolMessage);
                        }
                    } else {
                        recordingConsumer.accept(AgentEvent.answer(answer));
                        conversationService.completeAssistant(
                            turn.assistantMessageId(), answer, metadataJson(runMetadata));
                        boolean hasPendingAction = runMetadata.getActions() != null && !runMetadata.getActions().isEmpty();
                        String finalStatus = hasPendingAction
                            ? AgentRunService.STATUS_WAITING_APPROVAL
                            : AgentRunService.STATUS_SUCCEEDED;
                        agentRunService.transitionStatus(runId, finalStatus, null);
                        if (hasPendingAction) {
                            pendingActions.reconcileRun(runId);
                        }
                        answered = true;
                        break;
                    }
                }

                if (!answered) {
                    String message = "已达到最大工具调用轮数，请缩小问题范围后重试。";
                    conversationService.failAssistant(turn.assistantMessageId(), message, metadataJson(runMetadata));
                    agentRunService.transitionStatus(runId, AgentRunService.STATUS_FAILED, message);
                    recordingConsumer.accept(AgentEvent.error(message));
                }
            } catch (CancellationException ex) {
                conversationService.cancelAssistant(
                    turn.assistantMessageId(), "生成已停止。", metadataJson(runMetadata));
                agentRunService.transitionStatus(runId, AgentRunService.STATUS_CANCELLED, "生成已停止。");
                throw ex;
            } catch (Exception ex) {
                log.error("Agent execution failed for userId={}", userId, ex);
                String storedMessage = "Agent execution failed: " + ex.getMessage();
                // BusinessException messages are written for users; anything else may
                // leak downstream endpoints or HTTP internals — send a generic line.
                String userFacingMessage = ex instanceof BusinessException
                    ? ex.getMessage()
                    : "Agent 执行失败，请稍后重试。";
                conversationService.failAssistant(turn.assistantMessageId(), storedMessage, metadataJson(runMetadata));
                agentRunService.transitionStatus(runId, AgentRunService.STATUS_FAILED, storedMessage);
                recordingConsumer.accept(AgentEvent.error(userFacingMessage));
            }
        } finally {
            agentRunService.releaseRunLock(conversation.getId(), runId);
        }
    }

    public void execute(Long userId, String query, String sessionId, Long currentNoteId, Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, null, sessionId, currentNoteId, eventConsumer);
    }

    public void execute(Long userId, String query, String sessionId, Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, sessionId, null, eventConsumer);
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public AgentActionApproveResponse approveAction(Long userId, String actionId) {
        AgentActionApproveResponse previous = pendingActions.approvedResult(userId, actionId);
        if (previous != null) return previous;
        AgentPendingAction action = pendingActions.claim(userId, actionId);
        if (action == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Agent action expired or not found");
        }

        Long noteId;
        try {
            noteId = switch (action.getType()) {
                case "create_note" -> toolExecutor.approveCreateNote(action);
                case "update_note" -> toolExecutor.approveUpdateNote(action);
                default -> throw new BusinessException(ResultCode.BAD_REQUEST, "Unsupported agent action");
            };
        } catch (RuntimeException ex) {
            pendingActions.restore(action);
            throw ex;
        }
        action.setResultNoteId(noteId);
        pendingActions.resolvePersisted(userId, action, "approved");
        return AgentActionApproveResponse.builder()
            .actionId(actionId)
            .type(action.getType())
            .noteId(noteId)
            .build();
    }

    @org.springframework.transaction.annotation.Transactional(rollbackFor = Exception.class)
    public void rejectAction(Long userId, String actionId) {
        AgentPendingAction action = pendingActions.claim(userId, actionId);
        if (action != null) {
            pendingActions.resolvePersisted(userId, action, "rejected");
        }
    }

    private void ensureNotCancelled(AtomicBoolean cancelled) {
        if (cancelled != null && cancelled.get()) {
            throw new CancellationException("Client disconnected");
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

    /**
     * Regenerate the answer to the last question.
     *
     * @param assistantMessageId stored reply to replace; {@code null} replaces the
     *                           conversation's trailing answer (the client cannot
     *                           know the id of a reply it just streamed).
     */
    public record RetryRequest(Long assistantMessageId) {
    }
}
