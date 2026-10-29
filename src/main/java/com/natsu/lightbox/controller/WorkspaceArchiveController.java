package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.service.WorkspaceArchiveService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/workspace/archive")
public class WorkspaceArchiveController {
    private final WorkspaceArchiveService archives;

    @GetMapping
    @com.natsu.lightbox.common.aop.RateLimit(
            permits = 3,
            windowSeconds = 60,
            key = "archive-export")
    public ResponseEntity<byte[]> exportWorkspace() {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=lightbox-workspace.zip")
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(archives.exportWorkspace());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @com.natsu.lightbox.common.aop.RateLimit(
            permits = 3,
            windowSeconds = 60,
            key = "archive-import")
    public ApiResponse<WorkspaceArchiveService.ImportResult> importWorkspace(
            @RequestParam MultipartFile file) {
        return ApiResponse.success(archives.importWorkspace(file));
    }
}
