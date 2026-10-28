package com.natsu.lightbox.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentEvent;
import com.natsu.lightbox.service.agent.AgentRunService;
import com.natsu.lightbox.service.agent.AgentService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiPrompts;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.AgentRunEventResponse;
import com.natsu.lightbox.vo.AgentRunResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/agent")
public class AgentController {
    private static final Logger log = LoggerFactory.getLogger(AgentController.class);
    private static final long HEARTBEAT_INTERVAL_SECONDS = 20;

    private final AgentService agentService;
    private final AgentRunService agentRunService;
    private final AiClient aiClient;
    private final ObjectMapper objectMapper;
    private final Executor aiTaskExecutor;
    private final UserAiQuotaService userAiQuotaService;
    private final ScheduledExecutorService heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(running -> {
        Thread thread = new Thread(running, "lightbox-sse-heartbeat");
        thread.setDaemon(true);
        return thread;
    });

    public AgentController(AgentService agentService,
                           AgentRunService agentRunService,
                           AiClient aiClient,
                           ObjectMapper objectMapper,
                           @Qualifier("aiTaskExecutor") Executor aiTaskExecutor) {
        this(agentService, agentRunService, aiClient, objectMapper, aiTaskExecutor, null);
    }

    @Autowired
    public AgentController(AgentService agentService,
                           AgentRunService agentRunService,
                           AiClient aiClient,
                           ObjectMapper objectMapper,
                           @Qualifier("aiTaskExecutor") Executor aiTaskExecutor,
                           @Autowired(required = false) UserAiQuotaService userAiQuotaService) {
        this.agentService = agentService;
        this.agentRunService = agentRunService;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
        this.aiTaskExecutor = aiTaskExecutor;
        this.userAiQuotaService = userAiQuotaService;
    }

    @OperationLog(module = "AGENT", operationType = "CHAT", description = "Agent chat")
    @RequireDemoCapability(value = DemoCapability.AGENT, consumeAiQuota = true)
    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(@Valid @RequestBody AgentChatRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (userAiQuotaService != null) {
            userAiQuotaService.consume(userId);
        }
        // No emitter timeout: an agent turn can legitimately run for minutes.
        // Liveness is maintained by SSE heartbeats and disconnect cancellation below.
        SseEmitter emitter = new SseEmitter(0L);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        SecurityContext taskContext = SecurityContextHolder.createEmptyContext();
        taskContext.setAuthentication(authentication);

        AtomicBoolean clientDisconnected = new AtomicBoolean(false);
        emitter.onError(throwable -> {
            log.debug("Agent chat stream ended", throwable);
            clientDisconnected.set(true);
        });
        emitter.onTimeout(() -> clientDisconnected.set(true));
        ScheduledFuture<?> heartbeat = startHeartbeat(emitter);

        try {
            aiTaskExecutor.execute(() -> {
                SecurityContext previousContext = SecurityContextHolder.getContext();
                try {
                    SecurityContextHolder.setContext(taskContext);
                    agentService.execute(userId, request.query, request.conversationId, request.sessionId,
                        request.currentNoteId, retryRequest(request), clientDisconnected,
                        event -> sendEvent(emitter, event.type(), event));
                    emitter.complete();
                } catch (CancellationException ex) {
                    log.debug("Agent chat connection closed for userId={}", userId);
                    emitter.complete();
                } catch (Exception ex) {
                    log.error("Agent chat failed", ex);
                    sendErrorAndComplete(emitter, "Agent 请求失败，请稍后重试");
                } finally {
                    heartbeat.cancel(false);
                    SecurityContextHolder.setContext(previousContext);
                }
            });
        } catch (RejectedExecutionException ex) {
            heartbeat.cancel(false);
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "AI service is busy, please try again shortly");
        }

        return emitter;
    }

    @OperationLog(module = "AI", operationType = "OPERATE_TEXT", description = "AI text operation")
    @RequireDemoCapability(value = DemoCapability.AGENT, consumeAiQuota = true)
    @PostMapping(value = "/operate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter operate(@Valid @RequestBody AiOperateRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        if (userAiQuotaService != null) {
            userAiQuotaService.consume(userId);
        }
        SseEmitter emitter = new SseEmitter(0L);
        AtomicBoolean clientDisconnected = new AtomicBoolean(false);
        emitter.onError(throwable -> {
            log.debug("AI operation stream ended", throwable);
            clientDisconnected.set(true);
        });
        emitter.onTimeout(() -> clientDisconnected.set(true));
        ScheduledFuture<?> heartbeat = startHeartbeat(emitter);

        try {
            aiTaskExecutor.execute(() -> {
                try {
                    String systemPrompt = AiPrompts.operateSystemPrompt(request.operation);
                    String userPrompt = AiPrompts.operateUserPrompt(request.operation, request.text, request.targetLang);
                    String transformed = aiClient.transformText(systemPrompt, userPrompt);
                    if (clientDisconnected.get()) {
                        // Client is gone; do not spend more work on the response.
                        emitter.complete();
                        return;
                    }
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
                    sendErrorAndComplete(emitter, "AI 处理失败，请稍后重试");
                } finally {
                    heartbeat.cancel(false);
                }
            });
        } catch (RejectedExecutionException ex) {
            heartbeat.cancel(false);
            throw new BusinessException(ResultCode.TOO_MANY_REQUESTS, "AI service is busy, please try again shortly");
        }

        return emitter;
    }

    @OperationLog(module = "AGENT", operationType = "APPROVE_ACTION", description = "Approve agent action")
    @RequireDemoCapability(DemoCapability.AGENT_WRITE)
    @PostMapping("/actions/{actionId}/approve")
    public ApiResponse<AgentActionApproveResponse> approveAction(@PathVariable String actionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(agentService.approveAction(userId, actionId));
    }

    @OperationLog(module = "AGENT", operationType = "REJECT_ACTION", description = "Reject agent action")
    @RequireDemoCapability(DemoCapability.AGENT)
    @DeleteMapping("/actions/{actionId}")
    public ApiResponse<Void> rejectAction(@PathVariable String actionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        agentService.rejectAction(userId, actionId);
        return ApiResponse.success();
    }

    @OperationLog(module = "AGENT", operationType = "GET_RUN", description = "Get agent run status")
    @RequireDemoCapability(DemoCapability.AGENT)
    @GetMapping("/runs/{runId}")
    public ApiResponse<AgentRunResponse> getRun(@PathVariable Long runId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(agentRunService.getRun(userId, runId));
    }

    @OperationLog(module = "AGENT", operationType = "GET_RUN_EVENTS", description = "Get agent run events")
    @RequireDemoCapability(DemoCapability.AGENT)
    @GetMapping("/runs/{runId}/events")
    public ApiResponse<List<AgentRunEventResponse>> getRunEvents(@PathVariable Long runId,
                                                                 @RequestParam(value = "afterSeq", required = false) Long afterSeq) {
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(agentRunService.getEventsAfter(userId, runId, afterSeq));
    }

    /**
     * Keeps the SSE connection alive through proxies that would otherwise close it
     * during long tool calls with no data. A comment frame carries no event name,
     * so clients ignore it.
     */
    private ScheduledFuture<?> startHeartbeat(SseEmitter emitter) {
        return heartbeatScheduler.scheduleAtFixedRate(() -> {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (Exception ignored) {
                // Client is likely gone; the next real send or onError callback surfaces it.
            }
        }, HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private AgentService.RetryRequest retryRequest(AgentChatRequest request) {
        if (!Boolean.TRUE.equals(request.retry())) {
            return null;
        }
        return new AgentService.RetryRequest(request.retryMessageId());
    }

    private void sendEvent(SseEmitter emitter, String eventName, Object payload) {        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                .name(eventName)
                .data(objectMapper.writeValueAsString(payload));
            if (payload instanceof AgentEvent agentEvent && agentEvent.seq() != null) {
                builder.id(String.valueOf(agentEvent.seq()));
            }
            emitter.send(builder);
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
        Long currentNoteId,
        /** Regenerate the stored question's answer instead of adding a new turn. */
        Boolean retry,
        Long retryMessageId
    ) {}

    public record AiOperateRequest(
        @NotBlank String operation,
        @NotBlank String text,
        String targetLang
    ) {}
}
