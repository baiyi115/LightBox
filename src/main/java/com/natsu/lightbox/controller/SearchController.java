package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    @RateLimit(permits = 30, windowSeconds = 60, key = "search")
    @GetMapping("/notes")
    public ApiResponse<PageResponse<NoteSearchResponse>> searchNotes(@Valid NoteSearchRequest request) {
        return ApiResponse.success(noteSearchService.search(request));
    }

    @RateLimit(permits = 10, windowSeconds = 60, key = "ai-ask")
    @PostMapping("/ask")
    public ApiResponse<AiSearchAnswerResponse> ask(@Valid @RequestBody AiSearchRequest request) {
        return ApiResponse.success(noteSearchService.ask(request));
    }
}

