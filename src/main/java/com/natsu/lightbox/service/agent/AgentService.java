package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    private static final String SYSTEM_PROMPT =
            """
        You are the controlled AI assistant for the user's LightBox notes.
        Use tools to inspect the user's notes instead of inventing their contents or IDs.
        Notes form a page tree; when the user names a parent page, pass its ID as parent_note_id.
        When answering from note content use the exact ID of a supplied evidence citation in square brackets,
        for example [E42_1]. Never invent an ID or use numeric note IDs/result positions as citations.
        Search titles and excerpts are discovery leads. Only evidence text actually supplied with an E citation
        may support a clickable citation; a valid ID alone does not prove that your conclusion is supported.
        Create and update actions require user approval; never claim they completed before approval.
        When the user asks to create or modify a note, you MUST call create_note or update_note to prepare the
        confirmation card. Calling these tools does not write data immediately. Do not ask for confirmation only in prose.
        For summaries or exhaustive listings, discover the appropriate page tree with list_notes and paginate the
        selected scope. Search results are leads, not a complete list. Read known sources together with
        read_notes_batch, or use get_note_content for one source. Batches share a total output budget, not a
        per-note budget. Follow each source's next_offset while has_more=true; deferred means no text fit,
        unavailable/invalid_offset means no evidence was read. Retry fewer sources or a single read as needed.
        A final page is not proof that earlier ranges were read: use the automatic range ledger. Do not claim
        full coverage from titles/excerpts. The ledger tracks prior delivery, not presence in current context.
        Clarify or state the date range and date source. YYYY-MM-DD title prefixes can be filtered by list_notes;
        creation/update/import timestamps are not meeting dates. A bare 'recent' request may use the latest dated
        month present in the selected notes, but explicitly state that assumption rather than claiming it is current.
        Save a task checkpoint with save_task_progress after each page or substantive set of reads: include source
        IDs and offsets, confirmed findings, unread items, next cursor and unresolved questions. Use get_task_result
        to recover older evidence after context trimming. Repeating an identical read returns this run's cached
        result; advance the cursor/offset or change scope only when justified. The automatic ledger records unique
        listed IDs, unread counts and fully read notes. When a scope has has_more=false and unread=0, enumeration
        and reading are complete: synthesize your answer or recover specific evidence with get_task_result, rather
        than listing and reading everything again. There is no fixed model-round limit.
        Answer when the selected scope is covered, or explain missing evidence and ask for clarification when needed.
        Keep different clients/incidents separate. Repeated unresolved items do not prove ongoing failure across
        meetings. Preserve relative dates exactly unless you can resolve them from an explicit source date.
        """;

    private final AiClient aiClient;
    private final AgentConversationService conversationService;
    private final AgentPendingActionService pendingActions;
    private final AgentToolExecutor toolExecutor;
    private final AgentContextBudget contextBudget;
    private final ObjectMapper objectMapper;
    private final AgentRunService agentRunService;
    /**
     * Tools that only read can overlap: a model that asks for four notes in one
     * message currently waits for four round trips. Writes stay on the caller
     * thread because they reserve ids and create pending actions in order.
     */
    private static final Set<String> READ_ONLY_TOOLS = Set.of("search_notes", "get_note_content", "list_notes");

    private final ExecutorService readToolPool;

    public AgentService(
            AiClient aiClient,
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
        // Tools resolve the caller through SecurityUtils, so the request's security
        // context has to travel with the task. The pool is separate from the AI
        // task pool: agent turns are long, and sharing one would starve the batch.
        this.readToolPool = new DelegatingSecurityContextExecutorService(Executors.newFixedThreadPool(4, task -> {
            Thread thread = new Thread(task, "agent-read-tool");
            thread.setDaemon(true);
            return thread;
        }));
    }

    @PreDestroy
    void shutdownToolPool() {
        readToolPool.shutdownNow();
    }

    public void execute(
            Long userId,
            String query,
            Long conversationId,
            String legacySessionId,
            Long currentNoteId,
            Consumer<AgentEvent> eventConsumer) {
        execute(userId, query, conversationId, legacySessionId, currentNoteId, null, eventConsumer);
    }

    public void execute(
            Long userId,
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
    public void execute(
            Long userId,
            String query,
            Long conversationId,
            String legacySessionId,
            Long currentNoteId,
            RetryRequest retry,
            AtomicBoolean cancelled,
            Consumer<AgentEvent> eventConsumer) {
        AgentConversationEntity conversation =
                conversationService.resolveConversation(userId, conversationId, legacySessionId, query);
        // The run row doubles as the per-conversation lock, so this also works across instances.
        AgentRunEntity run =
                agentRunService.createAndAcquireRun(userId, conversation.getId(), "CHAT", query, currentNoteId);
        Long runId = run.getId();
        Consumer<AgentEvent> recordingConsumer = event -> agentRunService.publishEvent(runId, event, eventConsumer);

        Long initializingAssistantId = null;
        boolean executionStarted = false;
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
            initializingAssistantId = turn.assistantMessageId();
            agentRunService.linkAssistant(runId, turn.assistantMessageId());
            AgentRunMetadata runMetadata = new AgentRunMetadata();
            runMetadata.initializeEvidence(runId, objectMapper);

            List<AgentMessage> turnMessages = new ArrayList<>();
            turnMessages.add(AgentMessage.system(SYSTEM_PROMPT));
            turnMessages.addAll(history);
            AgentMessage userMessage = AgentMessage.user(query);
            AgentMessage contextMessage = toolExecutor.currentNoteContext(currentNoteId, runMetadata);
            if (contextMessage != null) {
                turnMessages.add(contextMessage);
            }
            turnMessages.add(userMessage);

            List<Map<String, Object>> tools = AgentToolCatalog.buildTools();

            executionStarted = true;
            try {
                recordingConsumer.accept(AgentEvent.conversationId(conversation.getId()));
                recordingConsumer.accept(AgentEvent.sessionId(String.valueOf(conversation.getId())));
                recordingConsumer.accept(AgentEvent.thinking("正在思考你的问题…"));
                while (true) {
                    ensureNotCancelled(cancelled);
                    toolExecutor.requireEvidenceAccess(runMetadata);
                    List<AgentMessage> requestMessages = contextBudget.fitRequestBudget(
                            turnMessages, userMessage, contextMessage, runMetadata.workingMemory(contextBudget));
                    runMetadata.observeRequest(requestMessages);
                    recordingConsumer.accept(
                            AgentEvent.references(objectMapper.writeValueAsString(runMetadata.evidenceReferences())));
                    String answer = aiClient.chatStream(requestMessages, tools, chunk -> {
                        if (!StringUtils.hasText(chunk)) {
                            return;
                        }
                        if (cancelled != null && cancelled.get()) {
                            throw new CancellationException("Client disconnected");
                        }
                        recordingConsumer.accept(AgentEvent.answerDelta(chunk));
                    });

                    ensureNotCancelled(cancelled);
                    if (!StringUtils.hasText(answer)) {
                        runMetadata.stop("EMPTY_MODEL_RESPONSE");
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
                            recordingConsumer.accept(AgentEvent.toolCall(tc.id(), tc.name(), tc.arguments()));
                        }
                        List<String> results = executeToolRound(
                                toolCalls, userId, recordingConsumer, runMetadata, turn, runId, cancelled);
                        for (int index = 0; index < toolCalls.size(); index++) {
                            AgentToolCall tc = toolCalls.get(index);
                            // Results land in request order no matter which thread produced
                            // them, so the step ledger (and get_task_result) stays stable.
                            String result = contextBudget.limitToTokenBudget(
                                    results.get(index), contextBudget.maxToolResultTokens());
                            AgentToolCall completedToolCall = tc.withResult(result);
                            completedToolCalls.add(completedToolCall);
                            runMetadata.addToolStep(
                                    completedToolCall.id(),
                                    completedToolCall.name(),
                                    completedToolCall.arguments(),
                                    result);
                            recordingConsumer.accept(
                                    AgentEvent.toolResult(completedToolCall.id(), completedToolCall.name(), result));
                        }
                        toolCalls = completedToolCalls;

                        if (runMetadata.blockedRound(toolCalls)) {
                            runMetadata.stop("BLOCKED_REPEATED_READ");
                            String blocked = "任务受阻：在提示调整策略后，相同读取仍返回相同结果，来源范围没有推进。已保留本次读取范围和证据；未完成部分需核对范围或补充来源后重新发起。";
                            conversationService.failAssistant(
                                    turn.assistantMessageId(), blocked, metadataJson(runMetadata));
                            agentRunService.transitionStatus(
                                    runId, AgentRunService.STATUS_FAILED, "BLOCKED_REPEATED_READ");
                            recordingConsumer.accept(AgentEvent.answer(blocked));
                            return;
                        }
                        turnMessages.add(AgentMessage.assistantWithToolCalls(toolCalls));
                        for (AgentToolCall tc : toolCalls) {
                            AgentMessage toolMessage = AgentMessage.tool(tc.id(), tc.name(), tc.result());
                            turnMessages.add(toolMessage);
                        }
                    } else {
                        answer = runMetadata.validateAnswer(answer);
                        runMetadata.stop(runMetadata.hasActions() ? "WAITING_APPROVAL" : "ANSWER_COMPLETED");
                        recordingConsumer.accept(AgentEvent.answer(answer));
                        conversationService.completeAssistant(
                                turn.assistantMessageId(), answer, metadataJson(runMetadata));
                        boolean hasPendingAction = runMetadata.getActions() != null
                                && !runMetadata.getActions().isEmpty();
                        String finalStatus = hasPendingAction
                                ? AgentRunService.STATUS_WAITING_APPROVAL
                                : AgentRunService.STATUS_SUCCEEDED;
                        agentRunService.transitionStatus(runId, finalStatus, null);
                        if (hasPendingAction) {
                            pendingActions.reconcileRun(runId);
                        }
                        return;
                    }
                }
            } catch (CancellationException ex) {
                runMetadata.stop("CLIENT_CANCELLED_OR_DISCONNECTED");
                conversationService.cancelAssistant(turn.assistantMessageId(), "生成已停止。", metadataJson(runMetadata));
                agentRunService.transitionStatus(runId, AgentRunService.STATUS_CANCELLED, "生成已停止。");
                throw ex;
            } catch (Exception ex) {
                runMetadata.stop("EXECUTION_ERROR");
                log.error("Agent execution failed for userId={}", userId, ex);
                String storedMessage = "Agent execution failed: " + ex.getMessage();
                // BusinessException messages are written for users; anything else may
                // leak downstream endpoints or HTTP internals — send a generic line.
                String userFacingMessage = ex instanceof BusinessException ? ex.getMessage() : "Agent 执行失败，请稍后重试。";
                conversationService.failAssistant(turn.assistantMessageId(), storedMessage, metadataJson(runMetadata));
                agentRunService.transitionStatus(runId, AgentRunService.STATUS_FAILED, storedMessage);
                recordingConsumer.accept(AgentEvent.error(userFacingMessage));
            }
        } catch (RuntimeException ex) {
            if (!executionStarted) {
                // Initialization happens before the main loop's error handler. Settle it too,
                // otherwise recovery would keep polling a RUNNING row with no executor left.
                try {
                    if (initializingAssistantId != null)
                        conversationService.failAssistant(initializingAssistantId, "Agent 初始化失败，请重新发起请求。", null);
                } finally {
                    agentRunService.transitionStatus(
                            runId, AgentRunService.STATUS_FAILED, "Agent initialization failed");
                }
            }
            throw ex;
        } finally {
            agentRunService.releaseRunLock(conversation.getId(), runId);
        }
    }

    public void execute(
            Long userId, String query, String sessionId, Long currentNoteId, Consumer<AgentEvent> eventConsumer) {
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
                default -> throw new BusinessException(ResultCode.BAD_REQUEST, "Unsupported agent action");};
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

    /**
     * Runs one round's tool calls. A batch made only of reads goes out together;
     * anything else (writes, confirmations, mixed batches) keeps strict order.
     */
    private List<String> executeToolRound(
            List<AgentToolCall> toolCalls,
            Long userId,
            Consumer<AgentEvent> eventConsumer,
            AgentRunMetadata runMetadata,
            AgentConversationService.AgentTurn turn,
            Long runId,
            AtomicBoolean cancelled) {
        List<String> results = new ArrayList<>(toolCalls.size());
        boolean parallel =
                toolCalls.size() > 1 && toolCalls.stream().allMatch(call -> READ_ONLY_TOOLS.contains(call.name()));
        if (parallel) {
            List<Future<String>> futures = new ArrayList<>(toolCalls.size());
            for (AgentToolCall toolCall : toolCalls) {
                futures.add(readToolPool.submit(
                        () -> runSingleTool(toolCall, userId, eventConsumer, runMetadata, turn, runId, cancelled)));
            }
            try {
                for (Future<String> future : futures) {
                    results.add(awaitTool(future));
                }
            } catch (RuntimeException ex) {
                // One cancelled read should stop the rest of the batch instead of
                // letting them run on for a request nobody is listening to.
                futures.forEach(future -> future.cancel(true));
                throw ex;
            }
            return results;
        }
        for (AgentToolCall toolCall : toolCalls) {
            results.add(runSingleTool(toolCall, userId, eventConsumer, runMetadata, turn, runId, cancelled));
        }
        return results;
    }

    private String runSingleTool(
            AgentToolCall toolCall,
            Long userId,
            Consumer<AgentEvent> eventConsumer,
            AgentRunMetadata runMetadata,
            AgentConversationService.AgentTurn turn,
            Long runId,
            AtomicBoolean cancelled) {
        ensureNotCancelled(cancelled);
        return toolExecutor.executeTool(toolCall, userId, eventConsumer, runMetadata, turn, runId);
    }

    private static String awaitTool(Future<String> future) {
        try {
            return future.get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof CancellationException cancellation) {
                throw cancellation;
            }
            // executeTool already turns its own failures into text; this only
            // covers something that escaped it, and must not abort the whole round.
            log.warn("Parallel tool task failed", cause);
            return "Tool execution error: " + cause.getMessage();
        }
    }

    private List<AgentToolCall> parseToolCalls(String rawResponse) {
        if (rawResponse.trim().startsWith("{")) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = objectMapper.readValue(rawResponse, Map.class);
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> toolCallsList = (List<Map<String, Object>>) map.get("tool_calls");
                if (toolCallsList != null) {
                    List<AgentToolCall> result = new ArrayList<>();
                    for (Map<String, Object> tc : toolCallsList) {
                        String id =
                                (String) tc.getOrDefault("id", UUID.randomUUID().toString());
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
    public record RetryRequest(Long assistantMessageId) {}
}
