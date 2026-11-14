package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentRecoveryService;
import com.natsu.lightbox.service.agent.AgentRunService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.AgentRecoveryResponse;
import com.natsu.lightbox.vo.AgentRunEventPageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/agent")
public class AgentRecoveryController {
    private final AgentRecoveryService recoveryService;
    private final AgentRunService runService;

    public AgentRecoveryController(AgentRecoveryService recoveryService, AgentRunService runService) {
        this.recoveryService = recoveryService;
        this.runService = runService;
    }

    @RequireDemoCapability(DemoCapability.AGENT)
    @GetMapping("/conversations/{conversationId}/recovery")
    public ApiResponse<AgentRecoveryResponse> getRecovery(@PathVariable Long conversationId) {
        return ApiResponse.success(recoveryService.getRecovery(SecurityUtils.getCurrentUserId(), conversationId));
    }

    @RequireDemoCapability(DemoCapability.AGENT)
    @GetMapping("/runs/{runId}/event-page")
    public ApiResponse<AgentRunEventPageResponse> getEventPage(
            @PathVariable Long runId,
            @RequestParam(value = "afterSeq", defaultValue = "0") Long afterSeq,
            @RequestParam(value = "limit", defaultValue = "100") Integer limit,
            @RequestParam(value = "throughSeq", required = false) Long throughSeq) {
        return ApiResponse.success(
                runService.getEventPage(SecurityUtils.getCurrentUserId(), runId, afterSeq, limit, throughSeq));
    }
}
