package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.SetupAdminRequest;
import com.natsu.lightbox.service.SetupService;
import com.natsu.lightbox.vo.SetupStatusResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/setup")
public class PublicSetupController {

    private final SetupService setupService;

    public PublicSetupController(SetupService setupService) {
        this.setupService = setupService;
    }

    @GetMapping("/status")
    public ApiResponse<SetupStatusResponse> status() {
        return ApiResponse.success(new SetupStatusResponse(setupService.needsSetup()));
    }

    @RateLimit(permits = 5, windowSeconds = 3600, key = "public-setup-admin")
    @PostMapping("/admin")
    public ApiResponse<UserProfileResponse> createAdmin(@Valid @RequestBody SetupAdminRequest request) {
        return ApiResponse.success(setupService.initializeAdmin(request));
    }
}
