package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.service.demo.DemoAiQuotaService;
import com.natsu.lightbox.service.demo.DemoSessionLifecycleService;
import com.natsu.lightbox.service.demo.DemoSessionResetService;
import com.natsu.lightbox.vo.DemoQuotaResponse;
import com.natsu.lightbox.vo.DemoResetResponse;
import com.natsu.lightbox.vo.DemoSessionStatusResponse;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/demo/session")
public class DemoSessionController {

    private final DemoSessionLifecycleService lifecycleService;
    private final DemoSessionResetService resetService;
    private final DemoAiQuotaService quotaService;

    public DemoSessionController(DemoSessionLifecycleService lifecycleService,
                                 DemoSessionResetService resetService,
                                 DemoAiQuotaService quotaService) {
        this.lifecycleService = lifecycleService;
        this.resetService = resetService;
        this.quotaService = quotaService;
    }

    @GetMapping
    public ApiResponse<DemoSessionStatusResponse> status() {
        return ApiResponse.success(lifecycleService.status());
    }

    @GetMapping("/quota")
    public ApiResponse<DemoQuotaResponse> quota() {
        return ApiResponse.success(quotaService.status());
    }

    @PostMapping("/heartbeat")
    public ApiResponse<DemoSessionStatusResponse> heartbeat() {
        return ApiResponse.success(lifecycleService.heartbeat());
    }

    @PostMapping("/reset")
    public ApiResponse<DemoResetResponse> reset() {
        return ApiResponse.success(resetService.reset());
    }

    @DeleteMapping
    public ApiResponse<Void> close() {
        lifecycleService.close();
        return ApiResponse.success();
    }
}
