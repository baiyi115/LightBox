package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.dto.DemoConfigUpdateRequest;
import com.natsu.lightbox.dto.SiteRegistrationUpdateRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.SiteConfigService;
import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.service.demo.DemoMetricsService;
import com.natsu.lightbox.service.demo.DemoPreviewCodeService;
import com.natsu.lightbox.service.demo.DemoReleaseService;
import com.natsu.lightbox.service.demo.DemoSessionLifecycleService;
import com.natsu.lightbox.service.demo.DemoTemplateService;
import com.natsu.lightbox.service.demo.DemoWorkspacePoolService;
import com.natsu.lightbox.vo.DemoConfigResponse;
import com.natsu.lightbox.vo.DemoMetricsResponse;
import com.natsu.lightbox.vo.DemoPoolStatusResponse;
import com.natsu.lightbox.vo.DemoPreviewCodeResponse;
import com.natsu.lightbox.vo.DemoReleaseResponse;
import com.natsu.lightbox.vo.DemoWorkspaceTokenResponse;
import com.natsu.lightbox.vo.SiteConfigResponse;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/demo")
@PreAuthorize("hasRole('ADMIN')")
public class AdminDemoController {

    private final DemoConfigService demoConfigService;
    private final DemoTemplateService demoTemplateService;
    private final DemoReleaseService demoReleaseService;
    private final DemoPreviewCodeService previewCodeService;
    private final DemoSessionLifecycleService lifecycleService;
    private final DemoMetricsService metricsService;
    private final DemoWorkspacePoolService poolService;
    private final SiteConfigService siteConfigService;

    public AdminDemoController(
            DemoConfigService demoConfigService,
            DemoTemplateService demoTemplateService,
            DemoReleaseService demoReleaseService,
            DemoPreviewCodeService previewCodeService,
            DemoSessionLifecycleService lifecycleService,
            DemoMetricsService metricsService,
            DemoWorkspacePoolService poolService,
            SiteConfigService siteConfigService) {
        this.demoConfigService = demoConfigService;
        this.demoTemplateService = demoTemplateService;
        this.demoReleaseService = demoReleaseService;
        this.previewCodeService = previewCodeService;
        this.lifecycleService = lifecycleService;
        this.metricsService = metricsService;
        this.poolService = poolService;
        this.siteConfigService = siteConfigService;
    }

    @GetMapping("/config")
    public ApiResponse<DemoConfigResponse> getConfig() {
        return ApiResponse.success(demoConfigService.getConfig());
    }

    @PutMapping("/config")
    public ApiResponse<DemoConfigResponse> updateConfig(@Valid @RequestBody DemoConfigUpdateRequest request) {
        return ApiResponse.success(demoConfigService.update(request, SecurityUtils.getActorUserId()));
    }

    @PostMapping("/template-session")
    public ApiResponse<DemoWorkspaceTokenResponse> createTemplateSession() {
        return ApiResponse.success(demoTemplateService.createSession(SecurityUtils.getActorUserId()));
    }

    @PostMapping("/preview-code")
    public ApiResponse<DemoPreviewCodeResponse> createPreviewCode() {
        return ApiResponse.success(previewCodeService.create(SecurityUtils.getActorUserId()));
    }

    @PostMapping("/releases")
    public ApiResponse<DemoReleaseResponse> publish() {
        return ApiResponse.success(demoReleaseService.publish(SecurityUtils.getActorUserId()));
    }

    @GetMapping("/releases")
    public ApiResponse<List<DemoReleaseResponse>> listReleases() {
        return ApiResponse.success(demoReleaseService.listReleases());
    }

    @PostMapping("/releases/{id}/publish")
    public ApiResponse<DemoReleaseResponse> rollback(@PathVariable("id") Long id) {
        return ApiResponse.success(demoReleaseService.rollback(id, SecurityUtils.getActorUserId()));
    }

    @PostMapping("/sessions/revoke-all")
    public ApiResponse<Map<String, Integer>> revokeAllSessions() {
        return ApiResponse.success(Map.of("revoked", lifecycleService.revokeAllActive()));
    }

    @GetMapping("/metrics")
    public ApiResponse<DemoMetricsResponse> metrics() {
        return ApiResponse.success(metricsService.metrics());
    }

    @GetMapping("/pool")
    public ApiResponse<DemoPoolStatusResponse> pool() {
        return ApiResponse.success(poolService.status());
    }

    /** Pre-warms after a release change; returns at once because cloning takes minutes. */
    @PostMapping("/pool/warm")
    public ApiResponse<DemoPoolStatusResponse> warmPool() {
        poolService.ensureWarmAsync();
        return ApiResponse.success(poolService.status());
    }

    @GetMapping("/site-config")
    public ApiResponse<SiteConfigResponse> getSiteConfig() {
        return ApiResponse.success(siteConfigService.getConfig());
    }

    @PutMapping("/site-config")
    public ApiResponse<SiteConfigResponse> updateSiteConfig(@Valid @RequestBody SiteRegistrationUpdateRequest request) {
        return ApiResponse.success(siteConfigService.updateRegistration(
                Boolean.TRUE.equals(request.registrationEnabled()), SecurityUtils.getActorUserId()));
    }
}
