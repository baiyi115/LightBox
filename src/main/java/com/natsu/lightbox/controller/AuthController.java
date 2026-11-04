package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.LoginRequest;
import com.natsu.lightbox.dto.RegisterRequest;
import com.natsu.lightbox.security.BearerTokens;
import com.natsu.lightbox.service.AuthService;
import com.natsu.lightbox.vo.LoginResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Auth")
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @RateLimit(permits = 5, windowSeconds = 3600, key = "auth-register")
    @OperationLog(module = "AUTH", operationType = "REGISTER", description = "User register")
    public ApiResponse<UserProfileResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ApiResponse.success(authService.register(request));
    }

    @PostMapping("/login")
    @OperationLog(module = "AUTH", operationType = "LOGIN", description = "User login")
    public ApiResponse<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ApiResponse.success(authService.login(request));
    }

    @PostMapping("/logout")
    @OperationLog(module = "AUTH", operationType = "LOGOUT", description = "User logout")
    public ApiResponse<Void> logout(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        authService.logout(BearerTokens.strip(authorization));
        return ApiResponse.success();
    }
}
