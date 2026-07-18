package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiPipelineTaskRunner;
import com.natsu.lightbox.service.SystemHealthService;
import com.natsu.lightbox.vo.AiPipelineDeadLetterResponse;
import com.natsu.lightbox.vo.SystemHealthResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "System")
@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final SystemHealthService systemHealthService;
    private final AiPipelineTaskRunner aiPipelineTaskRunner;

    public SystemController(SystemHealthService systemHealthService,
                            AiPipelineTaskRunner aiPipelineTaskRunner) {
        this.systemHealthService = systemHealthService;
        this.aiPipelineTaskRunner = aiPipelineTaskRunner;
    }

    @GetMapping("/ping")
    public ApiResponse<Map<String, String>> ping() {
        return ApiResponse.success(Map.of("status", "ok"));
    }

    @GetMapping("/health")
    public ApiResponse<SystemHealthResponse> health() {
        return ApiResponse.success(systemHealthService.check());
    }

    @GetMapping("/ai-pipeline/dead-letters")
    public ApiResponse<List<AiPipelineDeadLetterResponse>> aiPipelineDeadLetters(
        @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.success(aiPipelineTaskRunner.recentDeadLetters(
            SecurityUtils.getCurrentUserId(), limit));
    }
}

