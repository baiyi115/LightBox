package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.service.search.vector.VectorIndexMaintenance;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ai/index")
@PreAuthorize("hasRole('ADMIN')")
public class VectorIndexController {
    private final VectorIndexMaintenance maintenance;

    @GetMapping
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.success(maintenance.status());
    }

    @PostMapping("/rebuild")
    @com.natsu.lightbox.common.aop.RateLimit(
            permits = 30,
            windowSeconds = 60,
            key = "index-rebuild")
    public ApiResponse<Map<String, Object>> rebuild(
            @RequestParam(defaultValue = "0") long afterId) {
        if (afterId < 0) throw new IllegalArgumentException("Cursor must not be negative");
        return ApiResponse.success(maintenance.rebuild(afterId));
    }
}
