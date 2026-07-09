package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.common.MarkdownUtils;
import com.natsu.lightbox.common.OwnershipGuard;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.CreateNoteRequest;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.FolderEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteTagEntity;
import com.natsu.lightbox.mapper.FolderMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteTagMapper;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import com.natsu.lightbox.vo.NoteTreeNodeResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NoteService {

    private static final TypeReference<NoteDetailResponse> NOTE_DETAIL_TYPE = new TypeReference<>() {};
    private static final TypeReference<PageResponse<NoteSummaryResponse>> NOTE_SUMMARY_PAGE_TYPE = new TypeReference<>() {};

    private final NoteMapper noteMapper;
    private final FolderMapper folderMapper;
    private final NoteTagMapper noteTagMapper;
    private final TagService tagService;
    private final NoteSearchService noteSearchService;
    private final AiTagService aiTagService;
    private final NoteRevisionService noteRevisionService;
    private final NoteShareService noteShareService;
    private final AfterCommitExecutor afterCommitExecutor;
    private final NoteCacheService cacheService;
    private final AIPipelineService aiPipelineService;
    private final EmbeddingService embeddingService;

    public NoteService(NoteMapper noteMapper,
                       FolderMapper folderMapper,
                       NoteTagMapper noteTagMapper,
                       TagService tagService,
                       NoteSearchService noteSearchService,
                       AiTagService aiTagService,
                       NoteRevisionService noteRevisionService,
                       NoteShareService noteShareService,
                       AfterCommitExecutor afterCommitExecutor,
                       NoteCacheService cacheService,
                       AIPipelineService aiPipelineService,
                       EmbeddingService embeddingService) {
        this.noteMapper = noteMapper;
        this.folderMapper = folderMapper;
        this.noteTagMapper = noteTagMapper;
        this.tagService = tagService;
        this.noteSearchService = noteSearchService;
        this.aiTagService = aiTagService;
        this.noteRevisionService = noteRevisionService;
        this.noteShareService = noteShareService;
        this.afterCommitExecutor = afterCommitExecutor;
        this.cacheService = cacheService;
        this.aiPipelineService = aiPipelineService;
        this.embeddingService = embeddingService;
    }

    @Transactional(rollbackFor = Exception.class)
    public Long createNote(CreateNoteRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        Long folderId = validateFolder(request.getFolderId(), userId);
        Long parentId = validateParentNote(request.getParentId(), userId, null);

        NoteEntity noteEntity = new NoteEntity();
        String contentMd = normalizeContent(request.getContentMd());
        noteEntity.setUserId(userId);
        noteEntity.setTitle(request.getTitle().trim());
        noteEntity.setContentMd(contentMd);
        noteEntity.setContentPlain(MarkdownUtils.toPlainText(contentMd));
        noteEntity.setFolderId(folderId);
        noteEntity.setParentId(parentId);
        noteEntity.setSortOrder(normalizeSortOrder(request.getSortOrder()));
        noteEntity.setPinned(Boolean.TRUE.equals(request.getPinned()));
        noteEntity.setCreatedAt(LocalDateTime.now());
        noteEntity.setUpdatedAt(LocalDateTime.now());
        noteMapper.insert(noteEntity);

        tagService.replaceNoteTags(noteEntity.getId(), userId, request.getTagIds());
        afterCommitExecutor.execute("note-search-sync", () -> noteSearchService.sync(toNoteDocument(noteEntity)));
        afterCommitExecutor.execute("ai-pipeline", () -> aiPipelineService.afterNoteSaved(noteEntity));
        afterCommitExecutor.execute("ai-tag-recommendation", () -> aiTagService.sendRecommendationTask(noteEntity));
        afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
        return noteEntity.getId();
    }

    @Transactional(rollbackFor = Exception.class)
    public NoteDetailResponse updateNote(Long noteId, UpdateNoteRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        Long folderId = validateFolder(request.getFolderId(), userId);
        Long parentId = validateParentNote(request.getParentId(), userId, noteId);
        Integer sortOrder = normalizeSortOrder(request.getSortOrder());
        String contentMd = normalizeContent(request.getContentMd());
        String title = request.getTitle().trim();
        String contentPlain = MarkdownUtils.toPlainText(contentMd);
        Boolean pinned = Boolean.TRUE.equals(request.getPinned());
        Set<Long> nextTagIds = tagService.normalizeTagIds(request.getTagIds());
        Set<Long> currentTagIds = tagService.getNoteTagIds(noteId);
        boolean noteChanged = hasNoteChanged(noteEntity, title, contentMd, contentPlain, folderId, parentId, sortOrder, pinned);
        boolean tagChanged = !currentTagIds.equals(nextTagIds);

        if (!noteChanged && !tagChanged) {
            return toDetailResponse(noteEntity);
        }

        if (noteChanged) {
            noteRevisionService.saveSnapshotIfChanged(
                noteEntity, title, contentMd, contentPlain, folderId, parentId, sortOrder, pinned);
        }

        if (noteChanged || tagChanged) {
            noteEntity.setUpdatedAt(LocalDateTime.now());
        }
        if (noteChanged) {
            noteEntity.setTitle(title);
            noteEntity.setContentMd(contentMd);
            noteEntity.setContentPlain(contentPlain);
            noteEntity.setFolderId(folderId);
            noteEntity.setParentId(parentId);
            noteEntity.setSortOrder(sortOrder);
            noteEntity.setPinned(pinned);
            noteMapper.updateById(noteEntity);
        } else if (tagChanged) {
            noteMapper.updateById(noteEntity);
        }

        if (tagChanged) {
            tagService.replaceNoteTags(noteId, userId, nextTagIds, currentTagIds);
        }
        if (noteChanged) {
            afterCommitExecutor.execute("note-search-sync", () -> noteSearchService.sync(toNoteDocument(noteEntity)));
            afterCommitExecutor.execute("ai-pipeline", () -> aiPipelineService.afterNoteSaved(noteEntity));
            afterCommitExecutor.execute("ai-tag-recommendation", () -> aiTagService.sendRecommendationTask(noteEntity));
        }
        if (noteChanged || tagChanged) {
            afterCommitExecutor.execute("cache-evict-note", () -> cacheService.evict(
                NoteCacheService.noteDetailKey(userId, noteId)));
            afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
        }
        return toDetailResponse(noteEntity);
    }

    @Transactional(rollbackFor = Exception.class)
    public void deleteNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        LocalDateTime now = LocalDateTime.now();
        noteEntity.setDeletedAt(now);
        noteEntity.setUpdatedAt(now);
        noteMapper.updateById(noteEntity);
        noteShareService.disableShare(noteId, userId);
        afterCommitExecutor.execute("note-search-delete", () -> noteSearchService.delete(noteId, userId));
        afterCommitExecutor.execute("note-chunk-delete", () -> embeddingService.deleteChunks(noteId, userId));
        afterCommitExecutor.execute("cache-evict-note", () -> cacheService.evict(
            NoteCacheService.noteDetailKey(userId, noteId)));
        afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void restoreNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getNoteByUser(noteId, userId);
        if (noteEntity.getDeletedAt() == null) {
            return;
        }
        boolean detachParent = noteEntity.getParentId() != null && findActiveNoteByUser(noteEntity.getParentId(), userId) == null;
        LocalDateTime now = LocalDateTime.now();

        UpdateWrapper<NoteEntity> updateWrapper = new UpdateWrapper<NoteEntity>()
            .eq("id", noteId)
            .eq("user_id", userId)
            .isNotNull("deleted_at")
            .set("deleted_at", null)
            .set("updated_at", now);
        if (detachParent) {
            updateWrapper.set("parent_id", null);
            noteEntity.setParentId(null);
        }
        noteMapper.update(null, updateWrapper);
        noteEntity.setDeletedAt(null);
        noteEntity.setUpdatedAt(now);
        afterCommitExecutor.execute("note-search-sync", () -> noteSearchService.sync(toNoteDocument(noteEntity)));
        afterCommitExecutor.execute("ai-pipeline", () -> aiPipelineService.afterNoteSaved(noteEntity));
        afterCommitExecutor.execute("cache-evict-note", () -> cacheService.evict(
            NoteCacheService.noteDetailKey(userId, noteId)));
        afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void purgeNote(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getNoteByUser(noteId, userId);
        noteShareService.disableShare(noteId, userId);
        noteTagMapper.delete(new LambdaQueryWrapper<NoteTagEntity>().eq(NoteTagEntity::getNoteId, noteId));
        noteRevisionService.deleteByNoteId(noteId);
        noteMapper.deleteById(noteId);
        afterCommitExecutor.execute("note-search-delete", () -> noteSearchService.delete(noteId, userId));
        afterCommitExecutor.execute("note-chunk-delete", () -> embeddingService.deleteChunks(noteId, userId));
        afterCommitExecutor.execute("cache-evict-note", () -> cacheService.evict(
            NoteCacheService.noteDetailKey(userId, noteId)));
        afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
    }

    public NoteDetailResponse getNoteDetail(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoad(NoteCacheService.noteDetailKey(userId, noteId), NOTE_DETAIL_TYPE,
            () -> toDetailResponse(getActiveNoteByUser(noteId, userId)));
    }

    public PageResponse<NoteSummaryResponse> listNotes(NoteQueryRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoad(NoteCacheService.noteListKey(userId, "active", request), NOTE_SUMMARY_PAGE_TYPE,
            () -> listActiveNotes(userId, request));
    }

    private PageResponse<NoteSummaryResponse> listActiveNotes(Long userId, NoteQueryRequest request) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNull(NoteEntity::getDeletedAt)
            .orderByDesc(NoteEntity::getPinned, NoteEntity::getUpdatedAt, NoteEntity::getId);

        if (request.getFolderId() != null) {
            wrapper.eq(NoteEntity::getFolderId, request.getFolderId());
        }
        if (request.getPinned() != null) {
            wrapper.eq(NoteEntity::getPinned, request.getPinned());
        }
        if (request.getTagId() != null) {
            wrapper.apply(
                "EXISTS (SELECT 1 FROM note_tag nt WHERE nt.note_id = id AND nt.tag_id = {0})",
                request.getTagId());
        }

        Page<NoteEntity> page = noteMapper.selectPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
        List<NoteSummaryResponse> records = toSummaryResponses(page.getRecords());

        return PageResponse.<NoteSummaryResponse>builder()
            .pageNum(page.getCurrent())
            .pageSize(page.getSize())
            .total(page.getTotal())
            .records(records)
            .build();
    }

    public PageResponse<NoteSummaryResponse> listTrash(NoteQueryRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        return cacheService.getOrLoad(NoteCacheService.noteListKey(userId, "trash", request), NOTE_SUMMARY_PAGE_TYPE,
            () -> listDeletedNotes(userId, request));
    }

    private PageResponse<NoteSummaryResponse> listDeletedNotes(Long userId, NoteQueryRequest request) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNotNull(NoteEntity::getDeletedAt)
            .orderByDesc(NoteEntity::getDeletedAt, NoteEntity::getId);

        Page<NoteEntity> page = noteMapper.selectPage(new Page<>(request.getPageNum(), request.getPageSize()), wrapper);
        return PageResponse.<NoteSummaryResponse>builder()
            .pageNum(page.getCurrent())
            .pageSize(page.getSize())
            .total(page.getTotal())
            .records(toSummaryResponses(page.getRecords()))
            .build();
    }

    public List<NoteTreeNodeResponse> getNoteTree() {
        Long userId = SecurityUtils.getCurrentUserId();
        List<NoteEntity> notes = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNull(NoteEntity::getDeletedAt)
            .orderByAsc(NoteEntity::getSortOrder, NoteEntity::getId));

        Map<Long, NoteTreeNodeResponse> nodeMap = new LinkedHashMap<>();
        for (NoteEntity note : notes) {
            nodeMap.put(note.getId(), NoteTreeNodeResponse.builder()
                .id(note.getId())
                .title(note.getTitle())
                .parentId(note.getParentId())
                .folderId(note.getFolderId())
                .sortOrder(normalizeSortOrder(note.getSortOrder()))
                .build());
        }

        List<NoteTreeNodeResponse> roots = new ArrayList<>();
        for (NoteTreeNodeResponse node : nodeMap.values()) {
            NoteTreeNodeResponse parent = node.getParentId() == null ? null : nodeMap.get(node.getParentId());
            if (parent == null) {
                roots.add(node);
            } else {
                parent.getChildren().add(node);
            }
        }
        sortNoteTree(roots);
        return roots;
    }

    @Transactional(rollbackFor = Exception.class)
    public void pinNote(Long noteId, boolean pinned) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getActiveNoteByUser(noteId, userId);
        noteEntity.setPinned(pinned);
        noteEntity.setUpdatedAt(LocalDateTime.now());
        noteMapper.updateById(noteEntity);
        afterCommitExecutor.execute("note-search-sync", () -> noteSearchService.sync(toNoteDocument(noteEntity)));
        afterCommitExecutor.execute("ai-pipeline", () -> aiPipelineService.afterNoteSaved(noteEntity));
        afterCommitExecutor.execute("cache-evict-note", () -> cacheService.evict(
            NoteCacheService.noteDetailKey(userId, noteId)));
        afterCommitExecutor.execute("cache-evict-note-list", () -> evictNoteLists(userId));
    }

    private void evictNoteLists(Long userId) {
        cacheService.evictByPrefix(NoteCacheService.noteListPrefix(userId));
    }

    private NoteDetailResponse toDetailResponse(NoteEntity noteEntity) {
        return NoteDetailResponse.builder()
            .id(noteEntity.getId())
            .title(noteEntity.getTitle())
            .contentMd(noteEntity.getContentMd())
            .contentPlain(noteEntity.getContentPlain())
            .folderId(noteEntity.getFolderId())
            .parentId(noteEntity.getParentId())
            .sortOrder(normalizeSortOrder(noteEntity.getSortOrder()))
            .pinned(noteEntity.getPinned())
            .tags(tagService.listTagsByNoteId(noteEntity.getId()))
            .createdAt(noteEntity.getCreatedAt())
            .updatedAt(noteEntity.getUpdatedAt())
            .deletedAt(noteEntity.getDeletedAt())
            .build();
    }

    private List<NoteSummaryResponse> toSummaryResponses(List<NoteEntity> notes) {
        List<Long> noteIds = notes.stream().map(NoteEntity::getId).toList();
        Map<Long, List<TagResponse>> tagsByNoteId = tagService.listTagsByNoteIds(noteIds);
        return notes.stream()
            .map(note -> NoteSummaryResponse.builder()
                .id(note.getId())
                .title(note.getTitle())
                .folderId(note.getFolderId())
                .parentId(note.getParentId())
                .sortOrder(normalizeSortOrder(note.getSortOrder()))
                .pinned(note.getPinned())
                .tags(tagsByNoteId.getOrDefault(note.getId(), List.of()))
                .updatedAt(note.getUpdatedAt())
                .deletedAt(note.getDeletedAt())
                .build())
            .toList();
    }

    private void sortNoteTree(List<NoteTreeNodeResponse> nodes) {
        nodes.sort(Comparator.comparing(NoteTreeNodeResponse::getSortOrder)
            .thenComparing(NoteTreeNodeResponse::getId));
        for (NoteTreeNodeResponse node : nodes) {
            sortNoteTree(node.getChildren());
        }
    }

    private NoteEntity getNoteByUser(Long noteId, Long userId) {
        return OwnershipGuard.getOwned(noteMapper,
            NoteEntity::getId, noteId, NoteEntity::getUserId, userId,
            ResultCode.NOT_FOUND, "Note does not exist");
    }

    private NoteEntity getActiveNoteByUser(Long noteId, Long userId) {
        NoteEntity noteEntity = findActiveNoteByUser(noteId, userId);
        if (noteEntity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
        }
        return noteEntity;
    }

    private NoteEntity findActiveNoteByUser(Long noteId, Long userId) {
        return noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getId, noteId)
            .eq(NoteEntity::getUserId, userId)
            .isNull(NoteEntity::getDeletedAt));
    }

    private Long validateFolder(Long folderId, Long userId) {
        if (folderId == null || folderId <= 0) {
            return null;
        }
        FolderEntity folderEntity = folderMapper.selectOne(new LambdaQueryWrapper<FolderEntity>()
            .eq(FolderEntity::getId, folderId)
            .eq(FolderEntity::getUserId, userId));
        if (folderEntity == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Folder selection is invalid");
        }
        return folderId;
    }

    private Long validateParentNote(Long parentId, Long userId, Long currentNoteId) {
        if (parentId == null || parentId <= 0) {
            return null;
        }
        NoteEntity parent = findActiveNoteByUser(parentId, userId);
        if (parent == null) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Parent note selection is invalid");
        }
        Long cursor = parentId;
        while (cursor != null) {
            if (cursor.equals(currentNoteId)) {
                throw new BusinessException(ResultCode.BAD_REQUEST, "Parent note cannot be a child of itself");
            }
            NoteEntity cursorNote = findActiveNoteByUser(cursor, userId);
            cursor = cursorNote == null ? null : cursorNote.getParentId();
        }
        return parentId;
    }

    private Integer normalizeSortOrder(Integer sortOrder) {
        return sortOrder == null ? 0 : sortOrder;
    }

    private String normalizeContent(String contentMd) {
        return contentMd == null ? "" : contentMd;
    }

    private boolean hasNoteChanged(NoteEntity noteEntity,
                                   String title,
                                   String contentMd,
                                   String contentPlain,
                                   Long folderId,
                                   Long parentId,
                                   Integer sortOrder,
                                   Boolean pinned) {
        return !title.equals(noteEntity.getTitle())
            || !contentMd.equals(noteEntity.getContentMd())
            || !contentPlain.equals(noteEntity.getContentPlain())
            || !java.util.Objects.equals(folderId, noteEntity.getFolderId())
            || !java.util.Objects.equals(parentId, noteEntity.getParentId())
            || !java.util.Objects.equals(sortOrder, noteEntity.getSortOrder())
            || !java.util.Objects.equals(pinned, noteEntity.getPinned());
    }

    private NoteDocument toNoteDocument(NoteEntity noteEntity) {
        return NoteDocument.builder()
            .id(NoteSearchService.buildDocumentId(noteEntity.getId(), noteEntity.getUserId()))
            .noteId(noteEntity.getId())
            .userId(noteEntity.getUserId())
            .title(noteEntity.getTitle())
            .contentPlain(noteEntity.getContentPlain())
            .folderId(noteEntity.getFolderId())
            .pinned(noteEntity.getPinned())
            .updatedAt(noteEntity.getUpdatedAt())
            .build();
    }
}
