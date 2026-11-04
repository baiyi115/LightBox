package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.vo.NoteSearchResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Validated
@Tag(name = "Search")
@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final NoteSearchService noteSearchService;

    public SearchController(NoteSearchService noteSearchService) {
        this.noteSearchService = noteSearchService;
    }

    @RateLimit(permits = 120, windowSeconds = 60, key = "search")
    @GetMapping("/notes")
    public ApiResponse<PageResponse<NoteSearchResponse>> searchNotes(@Valid NoteSearchRequest request) {
        return ApiResponse.success(noteSearchService.search(request));
    }

}

