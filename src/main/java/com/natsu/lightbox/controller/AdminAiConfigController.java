package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.dto.AdminAiConfigTestRequest;
import com.natsu.lightbox.dto.AdminAiConfigUpdateRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.vo.AdminAiConfigResponse;
import com.natsu.lightbox.vo.AdminAiConfigTestResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Admin AI Config")
@RestController
@RequestMapping("/api/admin/ai")
@PreAuthorize("hasRole('ADMIN')")
public class AdminAiConfigController {

    private final AiConfigService aiConfigService;

    public AdminAiConfigController(AiConfigService aiConfigService) {
        this.aiConfigService = aiConfigService;
    }

    @GetMapping("/config")
    public ApiResponse<AdminAiConfigResponse> getConfig() {
        return ApiResponse.success(aiConfigService.getAdminConfig());
    }

    @PutMapping("/config")
    public ApiResponse<AdminAiConfigResponse> updateConfig(
        @Valid @RequestBody AdminAiConfigUpdateRequest request) {
        return ApiResponse.success(aiConfigService.updateConfig(SecurityUtils.getActorUserId(), request));
    }

    @PostMapping("/test")
    public ApiResponse<AdminAiConfigTestResponse> testConnection(
        @RequestBody(required = false) AdminAiConfigTestRequest request) {
        return ApiResponse.success(aiConfigService.testConnection(request));
    }
}
