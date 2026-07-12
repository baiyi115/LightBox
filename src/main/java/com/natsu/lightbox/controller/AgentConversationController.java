package com.natsu.lightbox.controller;

import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentConversationService;
import com.natsu.lightbox.vo.AgentConversationResponse;
import com.natsu.lightbox.vo.AgentMessageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequireDemoCapability(DemoCapability.AGENT)
@RequestMapping("/api/agent/conversations")
public class AgentConversationController {

    private final AgentConversationService conversationService;

    public AgentConversationController(AgentConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @OperationLog(module = "AGENT", operationType = "CREATE_CONVERSATION", description = "Create agent conversation")
    @PostMapping
    public ApiResponse<AgentConversationResponse> createConversation(
            @Valid @RequestBody(required = false) CreateConversationRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(conversationService.createConversation(
            userId, request == null ? null : request.title()));
    }

    @GetMapping
    public ApiResponse<PageResponse<AgentConversationResponse>> listConversations(
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) long pageSize) {
        return ApiResponse.success(conversationService.listConversations(
            SecurityUtils.getCurrentUserId(), pageNum, pageSize));
    }

    @GetMapping("/{conversationId}/messages")
    public ApiResponse<PageResponse<AgentMessageResponse>> listMessages(
            @PathVariable Long conversationId,
            @RequestParam(defaultValue = "1") @Min(1) long pageNum,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) long pageSize) {
        return ApiResponse.success(conversationService.listMessages(
            SecurityUtils.getCurrentUserId(), conversationId, pageNum, pageSize));
    }

    @OperationLog(module = "AGENT", operationType = "UPDATE_CONVERSATION", description = "Update agent conversation")
    @PatchMapping("/{conversationId}")
    public ApiResponse<AgentConversationResponse> updateConversation(
            @PathVariable Long conversationId,
            @Valid @RequestBody UpdateConversationRequest request) {
        return ApiResponse.success(conversationService.updateConversation(
            SecurityUtils.getCurrentUserId(), conversationId, request.title(), request.archived()));
    }

    @OperationLog(module = "AGENT", operationType = "DELETE_CONVERSATION", description = "Delete agent conversation")
    @DeleteMapping("/{conversationId}")
    public ApiResponse<Void> deleteConversation(@PathVariable Long conversationId) {
        conversationService.deleteConversation(SecurityUtils.getCurrentUserId(), conversationId);
        return ApiResponse.success();
    }

    public record CreateConversationRequest(@Size(max = 120) String title) {
    }

    public record UpdateConversationRequest(@Size(max = 120) String title, Boolean archived) {
    }
}
