package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.natsu.lightbox.common.TreeBuilder;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.OwnershipGuard;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.dto.CreateFolderRequest;
import com.natsu.lightbox.dto.UpdateFolderRequest;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FolderService {

    private final FolderMapper folderMapper;
    private final NoteMapper noteMapper;

    public FolderService(FolderMapper folderMapper, NoteMapper noteMapper) {
        this.folderMapper = folderMapper;
        this.noteMapper = noteMapper;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createFolder(CreateFolderRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Long parentId = normalizeId(request.getParentId());
        if (parentId != null) {
            getFolderByUser(parentId, userId);
        }

        FolderEntity folderEntity = new FolderEntity();
        folderEntity.setUserId(userId);
        folderEntity.setName(request.getName().trim());
        folderEntity.setParentId(parentId);
        folderEntity.setSortOrder(request.getSortOrder() == null ? 0 : request.getSortOrder());
        folderMapper.insert(folderEntity);
        return folderEntity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public void updateFolder(Long folderId, UpdateFolderRequest request) {
        FolderEntity folderEntity = getFolderByUser(folderId, SecurityUtils.getCurrentUserId());
        folderEntity.setName(request.getName().trim());
        folderMapper.updateById(folderEntity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteFolder(Long folderId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getFolderByUser(folderId, userId);

        if (hasChildFolders(folderId, userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "Folder contains child folders");
        }

        if (hasNotesInFolder(folderId, userId)) {
            throw new BusinessException(ResultCode.CONFLICT, "Folder contains notes");
        }

        folderMapper.deleteById(folderId);
    }

    public List<FolderTreeNodeResponse> getFolderTree() {
        Long userId = SecurityUtils.getCurrentUserId();
        List<FolderEntity> folders = folderMapper.selectList(new LambdaQueryWrapper<FolderEntity>()
            .eq(FolderEntity::getUserId, userId)
            .orderByAsc(FolderEntity::getSortOrder, FolderEntity::getId));

        List<FolderTreeNodeResponse> nodes = new ArrayList<>(folders.size());
        for (FolderEntity folder : folders) {
            nodes.add(FolderTreeNodeResponse.builder()
                .id(folder.getId())
                .name(folder.getName())
                .parentId(folder.getParentId())
                .sortOrder(folder.getSortOrder())
                .build());
        }

        return TreeBuilder.build(
            nodes,
            FolderTreeNodeResponse::getId,
            FolderTreeNodeResponse::getParentId,
            FolderTreeNodeResponse::getChildren,
            Comparator.comparing(FolderTreeNodeResponse::getSortOrder)
                .thenComparing(FolderTreeNodeResponse::getId));
    }

    private FolderEntity getFolderByUser(Long folderId, Long userId) {
        return OwnershipGuard.getOwned(folderMapper,
            FolderEntity::getId, folderId, FolderEntity::getUserId, userId,
            ResultCode.NOT_FOUND, "Folder does not exist");
    }

    private Long normalizeId(Long id) {
        return id == null || id <= 0 ? null : id;
    }

    private boolean hasChildFolders(Long folderId, Long userId) {
        return !folderMapper.selectObjs(new QueryWrapper<FolderEntity>()
                .select("id")
                .eq("user_id", userId)
                .eq("parent_id", folderId)
                .last("LIMIT 1"))
            .isEmpty();
    }

    private boolean hasNotesInFolder(Long folderId, Long userId) {
        return !noteMapper.selectObjs(new QueryWrapper<NoteEntity>()
                .select("id")
                .eq("user_id", userId)
                .eq("folder_id", folderId)
                .isNull("deleted_at")
                .last("LIMIT 1"))
            .isEmpty();
    }
}
