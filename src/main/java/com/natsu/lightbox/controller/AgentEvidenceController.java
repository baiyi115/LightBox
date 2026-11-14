package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentEvidenceService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/agent")
public class AgentEvidenceController {
    private final AgentEvidenceService evidence;

    public AgentEvidenceController(AgentEvidenceService evidence) {
        this.evidence = evidence;
    }

    @RequireDemoCapability(DemoCapability.AGENT)
    @GetMapping("/runs/{runId}/citations/{citationId}")
    public ApiResponse<Map<String, Object>> getCitation(@PathVariable Long runId, @PathVariable String citationId) {
        return ApiResponse.success(evidence.getCitation(SecurityUtils.getCurrentUserId(), runId, citationId));
    }
}
