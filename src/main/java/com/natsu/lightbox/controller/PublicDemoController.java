package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.ClientIpUtils;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.service.demo.DemoPreviewCodeService;
import com.natsu.lightbox.service.demo.DemoSessionService;
import com.natsu.lightbox.vo.DemoSessionResponse;
import com.natsu.lightbox.vo.PublicDemoStatusResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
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

    public PublicDemoController(DemoConfigService demoConfigService,
                                DemoSessionService demoSessionService,
                                DemoPreviewCodeService previewCodeService) {
        this.demoConfigService = demoConfigService;
        this.demoSessionService = demoSessionService;
        this.previewCodeService = previewCodeService;
    }

    @GetMapping("/status")
    public ApiResponse<PublicDemoStatusResponse> status() {
        return ApiResponse.success(PublicDemoStatusResponse.from(demoConfigService.getConfig()));
    }

    @RateLimit(permits = 5, windowSeconds = 600, key = "public-demo-session")
    @PostMapping("/sessions")
    public ApiResponse<DemoSessionResponse> createSession(HttpServletRequest request) {
        return ApiResponse.success(demoSessionService.createPublicSession(ClientIpUtils.resolve(request)));
    }

    @RateLimit(permits = 10, windowSeconds = 600, key = "public-demo-preview")
    @PostMapping("/preview/exchange")
    public ApiResponse<DemoSessionResponse> exchangePreview(@RequestBody Map<String, String> body,
                                                            HttpServletRequest request) {
        String code = body == null ? null : body.get("code");
        return ApiResponse.success(previewCodeService.exchange(code, ClientIpUtils.resolve(request)));
    }
}
