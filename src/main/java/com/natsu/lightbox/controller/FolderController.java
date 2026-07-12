package com.natsu.lightbox.controller;

import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.dto.CreateFolderRequest;
import com.natsu.lightbox.dto.UpdateFolderRequest;
import com.natsu.lightbox.service.FolderService;
import com.natsu.lightbox.service.demo.DemoCapability;
import com.natsu.lightbox.service.demo.RequireDemoCapability;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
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

@Tag(name = "Folder")
@RestController
@RequestMapping("/api/folders")
public class FolderController {

    private final FolderService folderService;

    public FolderController(FolderService folderService) {
        this.folderService = folderService;
    }

    @PostMapping
    @RequireDemoCapability(DemoCapability.FOLDER_MANAGE)
    @OperationLog(module = "FOLDER", operationType = "CREATE", description = "Create folder")
    public ApiResponse<Long> createFolder(@Valid @RequestBody CreateFolderRequest request) {
        return ApiResponse.success(folderService.createFolder(request));
    }

    @PutMapping("/{id}")
    @RequireDemoCapability(DemoCapability.FOLDER_MANAGE)
    @OperationLog(module = "FOLDER", operationType = "UPDATE", description = "Update folder")
    public ApiResponse<Void> updateFolder(@PathVariable Long id, @Valid @RequestBody UpdateFolderRequest request) {
        folderService.updateFolder(id, request);
        return ApiResponse.success();
    }

    @DeleteMapping("/{id}")
    @RequireDemoCapability(DemoCapability.FOLDER_MANAGE)
    @OperationLog(module = "FOLDER", operationType = "DELETE", description = "Delete folder")
    public ApiResponse<Void> deleteFolder(@PathVariable Long id) {
        folderService.deleteFolder(id);
        return ApiResponse.success();
    }

    @GetMapping("/tree")
    public ApiResponse<List<FolderTreeNodeResponse>> getFolderTree() {
        return ApiResponse.success(folderService.getFolderTree());
    }
}

