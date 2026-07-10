package com.natsu.lightbox.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentEvent;
import com.natsu.lightbox.service.agent.AgentService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiPrompts;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/agent")
public class AgentController {
    private static final Logger log = LoggerFactory.getLogger(AgentController.class);

    private final AgentService agentService;
    private final AiClient aiClient;
    private final ObjectMapper objectMapper;
    private final Executor aiTaskExecutor;

    public AgentController(AgentService agentService,
                           AiClient aiClient,
                           ObjectMapper objectMapper,
                           @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this.agentService = agentService;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
        this.aiTaskExecutor = aiTaskExecutor;
    }

    @OperationLog(module = "AGENT", operationType = "CHAT", description = "Agent chat")
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody AgentChatRequest request) {
        SseEmitter emitter = new SseEmitter(120_000L);
        Long userId = SecurityUtils.getCurrentUserId();
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        SecurityContext taskContext = SecurityContextHolder.createEmptyContext();
        taskContext.setAuthentication(authentication);

        aiTaskExecutor.execute(() -> {
            SecurityContext previousContext = SecurityContextHolder.getContext();
            try {
                SecurityContextHolder.setContext(taskContext);
                agentService.execute(userId, request.query, request.conversationId, request.sessionId, request.currentNoteId,
                    event -> sendEvent(emitter, event.type(), event));
                emitter.complete();
            } catch (CancellationException ex) {
                log.debug("Agent chat connection closed for userId={}", userId);
                emitter.complete();
            } catch (Exception ex) {
                log.error("Agent chat failed", ex);
                sendErrorAndComplete(emitter, "Agent request failed. Please try again.");
            } finally {
                SecurityContextHolder.setContext(previousContext);
            }
        });

        emitter.onTimeout(emitter::complete);
        emitter.onError(throwable -> log.debug("Agent chat stream ended", throwable));

        return emitter;
    }

    @OperationLog(module = "AI", operationType = "OPERATE_TEXT", description = "AI text operation")
    @PostMapping(value = "/operate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter operate(@Valid @RequestBody AiOperateRequest request) {
        SseEmitter emitter = new SseEmitter(60_000L);

        aiTaskExecutor.execute(() -> {
            try {
                String systemPrompt = switch (request.operation) {
                    case "rewrite" ->
                        "You are a professional text editor. Rewrite text to be clearer and more engaging. Preserve original meaning and language. Output ONLY the rewritten text.";
                    case "translate" ->
                        "You are a professional translator. Translate text accurately. Output ONLY the translated text.";
                    case "expand" ->
                        "You are a creative writer. Expand text with more detail and examples while keeping the same tone and language. Output ONLY the expanded text.";
                    case "continue" ->
                        "You are a creative writer. Continue writing from where the text leaves off, same style and language. Output ONLY the continuation.";
                    case "summarize" ->
                        "You are a professional editor. Summarize the text into a concise paragraph capturing its key points. Keep the same language. Output ONLY the summary.";
                    default ->
                        throw new IllegalArgumentException("Unknown operation: " + request.operation);
                };

                String userPrompt;
                if ("translate".equals(request.operation)) {
                    userPrompt = AiPrompts.translateSelection(
                        request.text, request.targetLang != null ? request.targetLang : "English");
                } else {
                    userPrompt = switch (request.operation) {
                        case "rewrite" -> AiPrompts.rewriteSelection(request.text);
                        case "expand" -> AiPrompts.expandSelection(request.text);
                        case "continue" -> AiPrompts.continueWriting(request.text);
                        case "summarize" -> AiPrompts.summarizeSelection(request.text);
                        default -> request.text;
                    };
                }

                String transformed = aiClient.transformText(systemPrompt, userPrompt);
                if (transformed != null && !transformed.isEmpty()) {
                    sendEvent(emitter, "result", Map.of("text", transformed));
                } else {
                    sendEvent(emitter, "error", AgentEvent.error("AI returned an empty response."));
                }
                emitter.complete();
            } catch (CancellationException ex) {
                log.debug("AI operation connection closed");
                emitter.complete();
            } catch (Exception ex) {
                log.error("AI operation failed", ex);
                sendErrorAndComplete(emitter, "AI operation failed. Please try again.");
            }
        });

        emitter.onTimeout(emitter::complete);
        emitter.onError(throwable -> log.debug("AI operation stream ended", throwable));

        return emitter;
    }

    @OperationLog(module = "AGENT", operationType = "APPROVE_ACTION", description = "Approve agent action")
    @PostMapping("/actions/{actionId}/approve")
    public ApiResponse<AgentActionApproveResponse> approveAction(@PathVariable String actionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(agentService.approveAction(userId, actionId));
    }

    @OperationLog(module = "AGENT", operationType = "REJECT_ACTION", description = "Reject agent action")
    @DeleteMapping("/actions/{actionId}")
    public ApiResponse<Void> rejectAction(@PathVariable String actionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        agentService.rejectAction(userId, actionId);
        return ApiResponse.success();
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event()
                .name(eventName)
                .data(objectMapper.writeValueAsString(payload)));
        } catch (IOException | IllegalStateException ex) {
            CancellationException cancellation = new CancellationException("SSE connection closed");
            cancellation.initCause(ex);
            throw cancellation;
        }
    }

    private void sendErrorAndComplete(SseEmitter emitter, String message) {
        try {
            sendEvent(emitter, "error", AgentEvent.error(message));
        } catch (CancellationException ignored) {
            log.debug("Unable to send terminal SSE error because the connection is closed");
        } finally {
            emitter.complete();
        }
    }

    public record AgentChatRequest(
        @NotBlank @Size(max = 3000) String query,
        Long conversationId,
        String sessionId,
        Long currentNoteId
    ) {}

    public record AiOperateRequest(
        @NotBlank String operation,
        @NotBlank String text,
        String targetLang
    ) {}
}
