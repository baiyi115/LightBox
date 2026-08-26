package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.UpdateNoteShareRequest;
import com.natsu.lightbox.service.NoteShareService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.NoteShareResponse;
import com.natsu.lightbox.vo.PublicNoteResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Share")
@RestController
@RequestMapping("/api")
public class NoteShareController {

    private final NoteShareService noteShareService;

    public NoteShareController(NoteShareService noteShareService) {
        this.noteShareService = noteShareService;
    }

    @PostMapping("/notes/{id}/share")
    @RequireDemoCapability(DemoCapability.SHARE)
    @OperationLog(module = "NOTE_SHARE", operationType = "ENABLE", description = "Enable note share")
    public ApiResponse<NoteShareResponse> enableShare(@PathVariable Long id,
                                                      @RequestBody(required = false) UpdateNoteShareRequest request) {
        return ApiResponse.success(noteShareService.enableShare(id, request));
    }

    @GetMapping("/notes/{id}/share")
    public ApiResponse<NoteShareResponse> getShare(@PathVariable Long id) {
        return ApiResponse.success(noteShareService.getShare(id));
    }

    @DeleteMapping("/notes/{id}/share")
    @RequireDemoCapability(DemoCapability.SHARE)
    @OperationLog(module = "NOTE_SHARE", operationType = "DISABLE", description = "Disable note share")
    public ApiResponse<Void> disableShare(@PathVariable Long id) {
        noteShareService.disableShare(id);
        return ApiResponse.success();
    }

    @GetMapping("/public/shares/{token}")
    @RateLimit(permits = 60, windowSeconds = 60, key = "public-share-view")
    public ApiResponse<PublicNoteResponse> getPublicNote(@PathVariable String token) {
        return ApiResponse.success(noteShareService.getPublicNote(token));
    }
}
