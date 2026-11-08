package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.ClientIpResolver;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.service.demo.DemoPreviewCodeService;
import com.natsu.lightbox.service.demo.DemoSessionService;
import com.natsu.lightbox.service.demo.DemoWorkspacePoolService;
import com.natsu.lightbox.vo.DemoPreviewSessionResponse;
import com.natsu.lightbox.vo.DemoSessionResponse;
import com.natsu.lightbox.vo.PublicDemoStatusResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/demo")
public class PublicDemoController {

    private final DemoConfigService demoConfigService;
    private final DemoSessionService demoSessionService;
    private final DemoPreviewCodeService previewCodeService;
    private final DemoWorkspacePoolService poolService;
    private final ClientIpResolver clientIpResolver;

    public PublicDemoController(
            DemoConfigService demoConfigService,
            DemoSessionService demoSessionService,
            DemoPreviewCodeService previewCodeService,
            DemoWorkspacePoolService poolService,
            ClientIpResolver clientIpResolver) {
        this.demoConfigService = demoConfigService;
        this.demoSessionService = demoSessionService;
        this.previewCodeService = previewCodeService;
        this.poolService = poolService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/status")
    public ApiResponse<PublicDemoStatusResponse> status() {
        boolean warmingUp = poolService.isWarmingUp();
        if (warmingUp) {
            // An empty pool is the one moment a visitor is waiting; start a fill now
            // instead of waiting for the next scheduled tick.
            poolService.ensureWarmAsync();
        }
        return ApiResponse.success(PublicDemoStatusResponse.from(demoConfigService.getConfig(), warmingUp));
    }

    @RateLimit(permits = 5, windowSeconds = 600, key = "public-demo-session")
    @PostMapping("/sessions")
    public ApiResponse<DemoSessionResponse> createSession(HttpServletRequest request) {
        return ApiResponse.success(demoSessionService.createPublicSession(clientIpResolver.resolve(request)));
    }

    @RateLimit(permits = 10, windowSeconds = 600, key = "public-demo-preview")
    @PostMapping("/preview/exchange")
    public ApiResponse<DemoPreviewSessionResponse> exchangePreview(
            @RequestBody Map<String, String> body, HttpServletRequest request) {
        String code = body == null ? null : body.get("code");
        return ApiResponse.success(previewCodeService.exchange(code, clientIpResolver.resolve(request)));
    }

    /**
     * Polls a preview that is still cloning. Returns PREPARING until the
     * workspace is ready, then the session token.
     */
    @RateLimit(permits = 200, windowSeconds = 600, key = "public-demo-preview-status")
    @GetMapping("/preview/sessions/{sessionId}")
    public ApiResponse<DemoPreviewSessionResponse> previewSession(@PathVariable String sessionId) {
        return ApiResponse.success(previewCodeService.status(sessionId));
    }
}
