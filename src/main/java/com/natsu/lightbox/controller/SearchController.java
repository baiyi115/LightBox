package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.aop.RateLimit;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.dto.SearchIndexRepairRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.SearchIndexMaintenanceService;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import com.natsu.lightbox.vo.SearchIndexRepairResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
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
    private final SearchIndexMaintenanceService searchIndexMaintenanceService;
    private final UserAiQuotaService userAiQuotaService;

    public SearchController(NoteSearchService noteSearchService,
                            SearchIndexMaintenanceService searchIndexMaintenanceService) {
        this(noteSearchService, searchIndexMaintenanceService, null);
    }

    @Autowired
    public SearchController(NoteSearchService noteSearchService,
                            SearchIndexMaintenanceService searchIndexMaintenanceService,
                            @Autowired(required = false) UserAiQuotaService userAiQuotaService) {
        this.noteSearchService = noteSearchService;
        this.searchIndexMaintenanceService = searchIndexMaintenanceService;
        this.userAiQuotaService = userAiQuotaService;
    }

    @RateLimit(permits = 30, windowSeconds = 60, key = "search")
    @GetMapping("/notes")
    public ApiResponse<PageResponse<NoteSearchResponse>> searchNotes(@Valid NoteSearchRequest request) {
        return ApiResponse.success(noteSearchService.search(request));
    }

    @RateLimit(permits = 10, windowSeconds = 60, key = "ai-ask")
    @RequireDemoCapability(value = DemoCapability.AGENT, consumeAiQuota = true)
    @PostMapping("/ask")
    public ApiResponse<AiSearchAnswerResponse> ask(@Valid @RequestBody AiSearchRequest request) {
        if (userAiQuotaService != null) {
            Long userId = SecurityUtils.getCurrentUserId();
            userAiQuotaService.consume(userId);
        }
        return ApiResponse.success(noteSearchService.ask(request));
    }

    @OperationLog(module = "SEARCH", operationType = "REPAIR_INDEX", description = "Repair search index")
    @RateLimit(permits = 3, windowSeconds = 3600, key = "search-index-repair")
    @PostMapping("/index/repair")
    @PreAuthorize("hasAnyRole('USER','ADMIN')")
    public ApiResponse<SearchIndexRepairResponse> repairIndex(@RequestBody(required = false) SearchIndexRepairRequest request) {
        boolean rebuildAiIndex = request != null && Boolean.TRUE.equals(request.getRebuildAiIndex());
        return ApiResponse.success(searchIndexMaintenanceService.repairUserIndex(
            SecurityUtils.getCurrentUserId(), rebuildAiIndex));
    }
}

