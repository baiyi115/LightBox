package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.dto.BatchDeleteTagsRequest;
import com.natsu.lightbox.dto.BindNoteTagsRequest;
import com.natsu.lightbox.dto.CreateTagRequest;
import com.natsu.lightbox.dto.UpdateTagRequest;
import com.natsu.lightbox.service.TagService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.TagResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Tag")
@RestController
@RequestMapping("/api")
public class TagController {

    private final TagService tagService;

    public TagController(TagService tagService) {
        this.tagService = tagService;
    }

    @PostMapping("/tags")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "CREATE", description = "Create tag")
    public ApiResponse<Long> createTag(@Valid @RequestBody CreateTagRequest request) {
        return ApiResponse.success(tagService.createTag(request));
    }

    @PutMapping("/tags/{id}")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "UPDATE", description = "Update tag")
    public ApiResponse<Void> updateTag(@PathVariable Long id, @Valid @RequestBody UpdateTagRequest request) {
        tagService.updateTag(id, request);
        return ApiResponse.success();
    }

    @DeleteMapping("/tags/{id}")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "DELETE", description = "Delete tag")
    public ApiResponse<Void> deleteTag(@PathVariable Long id) {
        tagService.deleteTag(id);
        return ApiResponse.success();
    }

    @DeleteMapping("/tags")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "BATCH_DELETE", description = "Batch delete tags")
    public ApiResponse<Integer> deleteTags(@Valid @RequestBody BatchDeleteTagsRequest request) {
        return ApiResponse.success(tagService.deleteTags(request.getTagIds()));
    }

    @PostMapping("/tags/batch-delete")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "BATCH_DELETE", description = "Batch delete tags")
    public ApiResponse<Integer> batchDeleteTags(@Valid @RequestBody BatchDeleteTagsRequest request) {
        return ApiResponse.success(tagService.deleteTags(request.getTagIds()));
    }

    @DeleteMapping("/tags/unused")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "DELETE_UNUSED", description = "Delete unused tags")
    public ApiResponse<Integer> deleteUnusedTags() {
        return ApiResponse.success(tagService.deleteUnusedTags());
    }

    @PostMapping("/tags/unused/cleanup")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "DELETE_UNUSED", description = "Delete unused tags")
    public ApiResponse<Integer> cleanupUnusedTags() {
        return ApiResponse.success(tagService.deleteUnusedTags());
    }

    @GetMapping("/tags")
    public ApiResponse<List<TagResponse>> listTags() {
        return ApiResponse.success(tagService.listTags());
    }

    @PostMapping("/notes/{id}/tags")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "BIND", description = "Bind note tags")
    public ApiResponse<Void> bindTags(@PathVariable Long id, @Valid @RequestBody BindNoteTagsRequest request) {
        tagService.bindTags(id, request);
        return ApiResponse.success();
    }

    @DeleteMapping("/notes/{id}/tags/{tagId}")
    @RequireDemoCapability(DemoCapability.TAG_MANAGE)
    @OperationLog(module = "TAG", operationType = "UNBIND", description = "Unbind note tag")
    public ApiResponse<Void> unbindTag(@PathVariable Long id, @PathVariable Long tagId) {
        tagService.unbindTag(id, tagId);
        return ApiResponse.success();
    }
}

