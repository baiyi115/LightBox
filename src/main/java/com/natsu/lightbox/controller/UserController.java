package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.dto.ChangePasswordRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.UserService;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.vo.UserProfileResponse;
import com.natsu.lightbox.vo.UserAiQuotaResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "User")
@RestController
@RequestMapping("/api/users")
public class UserController {

    private final UserService userService;
    private final UserAiQuotaService userAiQuotaService;

    public UserController(UserService userService) {
        this(userService, null);
    }

    @Autowired
    public UserController(UserService userService,
                          @Autowired(required = false) UserAiQuotaService userAiQuotaService) {
        this.userService = userService;
        this.userAiQuotaService = userAiQuotaService;
    }

    @GetMapping("/me")
    public ApiResponse<UserProfileResponse> getCurrentUser() {
        return ApiResponse.success(userService.getCurrentUser());
    }

    @GetMapping("/me/ai-quota")
    public ApiResponse<UserAiQuotaResponse> getAiQuota() {
        if (userAiQuotaService == null) {
            return ApiResponse.success(UserAiQuotaResponse.builder()
                .dailyQuota(0)
                .usedCount(0)
                .remainingQuota(null)
                .unlimited(true)
                .build());
        }
        Long userId = SecurityUtils.getCurrentUserId();
        return ApiResponse.success(userAiQuotaService.getQuota(userId));
    }

    @PutMapping("/me/password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        userService.changePassword(request);
        return ApiResponse.success();
    }
}

