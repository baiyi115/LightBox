package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteRevisionEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteRevisionMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.NoteRevisionResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NoteRevisionService {

    private static final int MAX_REVISIONS_PER_NOTE = 20;
    private static final long AUTO_REVISION_IDLE_SECONDS = 300;
    private static final long AUTO_REVISION_INTERVAL_SECONDS = 300;
    /** Matches NoteService: bounds the recursive parent walk. */
    private static final int MAX_PARENT_DEPTH = 100;

    private final NoteRevisionMapper noteRevisionMapper;
    private final NoteMapper noteMapper;
    private final NoteMutationSideEffects mutationSideEffects;
    private final NoteLinkService noteLinkService;

    public NoteRevisionService(
            NoteRevisionMapper noteRevisionMapper,
            NoteMapper noteMapper,
            NoteMutationSideEffects mutationSideEffects,
            NoteLinkService noteLinkService) {
        this.noteRevisionMapper = noteRevisionMapper;
        this.noteMapper = noteMapper;
        this.mutationSideEffects = mutationSideEffects;
        this.noteLinkService = noteLinkService;
    }

    /**
     * Captures the fields a revision snapshot needs from the pre-update entity.
     * Callers mutate the original entity in place for the CAS update, so the
     * snapshot must be taken from a copy made before mutation.
     */
    public static NoteEntity copyPreUpdateState(NoteEntity source) {
        NoteEntity copy = new NoteEntity();
        copy.setId(source.getId());
        copy.setUserId(source.getUserId());
        copy.setTitle(source.getTitle());
        copy.setContentMd(source.getContentMd());
        copy.setContentPlain(source.getContentPlain());
        copy.setParentId(source.getParentId());
        copy.setSortOrder(source.getSortOrder());
        copy.setPinned(source.getPinned());
        copy.setUpdatedAt(source.getUpdatedAt());
        return copy;
    }

    public void saveSnapshot(NoteEntity noteEntity) {
        if (noteEntity == null || noteEntity.getId() == null || noteEntity.getUserId() == null) {
            return;
        }

        saveSnapshotInternal(noteEntity, true);
    }

    public void saveSnapshotIfChanged(
            NoteEntity currentNote,
            String newTitle,
            String newContentMd,
            String newContentPlain,
            Long newParentId,
            Integer newSortOrder,
            Boolean newPinned) {
        if (!hasMeaningfulChange(
                currentNote, newTitle, newContentMd, newContentPlain, newParentId, newSortOrder, newPinned)) {
            return;
        }
        saveSnapshotInternal(currentNote, false);
    }

    private void saveSnapshotInternal(NoteEntity noteEntity, boolean force) {
        LocalDateTime now = LocalDateTime.now();
        if (!force && isInActiveEditSession(noteEntity.getUpdatedAt(), now)) {
            return;
        }

        NoteRevisionEntity latestRevision = findLatestRevision(noteEntity.getId());
        if (isSameSnapshot(latestRevision, noteEntity)) {
            return;
        }
        if (!force && shouldMergeWithLatest(latestRevision, now)) {
            return;
        }

        NoteRevisionEntity revisionEntity = new NoteRevisionEntity();
        revisionEntity.setNoteId(noteEntity.getId());
        revisionEntity.setUserId(noteEntity.getUserId());
        revisionEntity.setVersionNo(nextVersionNo(latestRevision));
        revisionEntity.setTitle(noteEntity.getTitle());
        revisionEntity.setContentMd(noteEntity.getContentMd());
        revisionEntity.setContentPlain(noteEntity.getContentPlain());
        revisionEntity.setParentId(noteEntity.getParentId());
        revisionEntity.setSortOrder(noteEntity.getSortOrder());
        revisionEntity.setPinned(Boolean.TRUE.equals(noteEntity.getPinned()));
        revisionEntity.setCreatedAt(now);
        noteRevisionMapper.insert(revisionEntity);
        trimOldRevisions(noteEntity.getId());
    }

    public PageResponse<NoteRevisionResponse> listRevisions(Long noteId, long pageNum, long pageSize) {
        Long userId = SecurityUtils.getCurrentUserId();
        getNoteByUser(noteId, userId);

        Page<NoteRevisionEntity> page = noteRevisionMapper.selectPage(
                new Page<>(pageNum, pageSize),
                new LambdaQueryWrapper<NoteRevisionEntity>()
                        .select(
                                NoteRevisionEntity::getId,
                                NoteRevisionEntity::getVersionNo,
                                NoteRevisionEntity::getTitle,
                                NoteRevisionEntity::getContentPlain,
                                NoteRevisionEntity::getCreatedAt)
                        .eq(NoteRevisionEntity::getNoteId, noteId)
                        .eq(NoteRevisionEntity::getUserId, userId)
                        .orderByDesc(NoteRevisionEntity::getVersionNo, NoteRevisionEntity::getId));

        List<NoteRevisionResponse> records =
                page.getRecords().stream().map(this::toRevisionResponse).toList();

        return PageResponse.<NoteRevisionResponse>builder()
                .pageNum(page.getCurrent())
                .pageSize(page.getSize())
                .total(page.getTotal())
                .records(records)
                .build();
    }

    public NoteRevisionResponse getRevisionDetail(Long noteId, Long revisionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getNoteByUser(noteId, userId);
        return toRevisionDetail(getRevisionByUser(noteId, revisionId, userId));
    }

    @Transactional(rollbackFor = Exception.class)
    public void restoreRevision(Long noteId, Long revisionId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity noteEntity = getNoteByUser(noteId, userId);
        NoteRevisionEntity revisionEntity = getRevisionByUser(noteId, revisionId, userId);

        NoteEntity preRestoreState = copyPreUpdateState(noteEntity);
        Long currentParentId = noteEntity.getParentId();
        Long restoredParentId = resolveRestoredParentId(revisionEntity.getParentId(), noteId, userId);

        noteEntity.setTitle(revisionEntity.getTitle());
        noteEntity.setContentMd(revisionEntity.getContentMd());
        noteEntity.setContentPlain(revisionEntity.getContentPlain());
        noteEntity.setParentId(restoredParentId);
        noteEntity.setSortOrder(revisionEntity.getSortOrder());
        noteEntity.setPinned(revisionEntity.getPinned());
        noteEntity.setUpdatedAt(LocalDateTime.now());
        if (noteMapper.updateById(noteEntity) == 0) {
            throw new BusinessException(
                    ResultCode.CONFLICT, "Note has been modified concurrently, please reload and retry");
        }
        if (restoredParentId == null && currentParentId != null) {
            // updateById skips null fields, so a restore that brings the page back
            // to the root level has to clear the old parent explicitly.
            noteMapper.update(
                    null,
                    new LambdaUpdateWrapper<NoteEntity>()
                            .eq(NoteEntity::getId, noteId)
                            .eq(NoteEntity::getUserId, userId)
                            .set(NoteEntity::getParentId, null));
        }
        noteLinkService.replaceLinks(noteId, userId, revisionEntity.getContentMd());
        saveSnapshot(preRestoreState);

        mutationSideEffects.afterContentChange(noteEntity);
    }

    public void deleteByNoteId(Long noteId) {
        noteRevisionMapper.delete(
                new LambdaQueryWrapper<NoteRevisionEntity>().eq(NoteRevisionEntity::getNoteId, noteId));
    }

    public List<String> findRevisionContents(Long noteId) {
        return noteRevisionMapper
                .selectList(new LambdaQueryWrapper<NoteRevisionEntity>()
                        .select(NoteRevisionEntity::getContentMd)
                        .eq(NoteRevisionEntity::getNoteId, noteId))
                .stream()
                .map(NoteRevisionEntity::getContentMd)
                .filter(java.util.Objects::nonNull)
                .toList();
    }

    private int nextVersionNo(NoteRevisionEntity latestRevision) {
        if (latestRevision == null || latestRevision.getVersionNo() == null) {
            return 1;
        }
        return latestRevision.getVersionNo() + 1;
    }

    private NoteRevisionEntity findLatestRevision(Long noteId) {
        List<NoteRevisionEntity> revisions = noteRevisionMapper.selectList(new LambdaQueryWrapper<NoteRevisionEntity>()
                .eq(NoteRevisionEntity::getNoteId, noteId)
                .orderByDesc(NoteRevisionEntity::getVersionNo, NoteRevisionEntity::getId)
                .last("LIMIT 1"));
        if (revisions.isEmpty()) {
            return null;
        }
        return revisions.get(0);
    }

    private void trimOldRevisions(Long noteId) {
        List<NoteRevisionEntity> revisions = noteRevisionMapper.selectList(new LambdaQueryWrapper<NoteRevisionEntity>()
                .select(NoteRevisionEntity::getId, NoteRevisionEntity::getVersionNo)
                .eq(NoteRevisionEntity::getNoteId, noteId)
                .orderByDesc(NoteRevisionEntity::getVersionNo, NoteRevisionEntity::getId));
        if (revisions.size() <= MAX_REVISIONS_PER_NOTE) {
            return;
        }
        List<Long> expiredIds = revisions.stream()
                .skip(MAX_REVISIONS_PER_NOTE)
                .map(NoteRevisionEntity::getId)
                .toList();
        if (!expiredIds.isEmpty()) {
            noteRevisionMapper.deleteByIds(expiredIds);
        }
    }

    private boolean hasMeaningfulChange(
            NoteEntity currentNote,
            String newTitle,
            String newContentMd,
            String newContentPlain,
            Long newParentId,
            Integer newSortOrder,
            Boolean newPinned) {
        if (currentNote == null) {
            return false;
        }
        return !Objects.equals(currentNote.getTitle(), newTitle)
                || !Objects.equals(currentNote.getContentMd(), newContentMd)
                || !Objects.equals(currentNote.getContentPlain(), newContentPlain)
                || !Objects.equals(currentNote.getParentId(), newParentId)
                || !Objects.equals(currentNote.getSortOrder(), newSortOrder)
                || !Objects.equals(Boolean.TRUE.equals(currentNote.getPinned()), Boolean.TRUE.equals(newPinned));
    }

    private boolean isInActiveEditSession(LocalDateTime updatedAt, LocalDateTime now) {
        if (updatedAt == null) {
            return false;
        }
        return updatedAt.plusSeconds(AUTO_REVISION_IDLE_SECONDS).isAfter(now);
    }

    private boolean shouldMergeWithLatest(NoteRevisionEntity latestRevision, LocalDateTime now) {
        if (latestRevision == null || latestRevision.getCreatedAt() == null) {
            return false;
        }
        return latestRevision
                .getCreatedAt()
                .plusSeconds(AUTO_REVISION_INTERVAL_SECONDS)
                .isAfter(now);
    }

    private boolean isSameSnapshot(NoteRevisionEntity latestRevision, NoteEntity noteEntity) {
        if (latestRevision == null || noteEntity == null) {
            return false;
        }
        return Objects.equals(latestRevision.getTitle(), noteEntity.getTitle())
                && Objects.equals(latestRevision.getContentMd(), noteEntity.getContentMd())
                && Objects.equals(latestRevision.getContentPlain(), noteEntity.getContentPlain())
                && Objects.equals(latestRevision.getParentId(), noteEntity.getParentId())
                && Objects.equals(latestRevision.getSortOrder(), noteEntity.getSortOrder())
                && Objects.equals(
                        Boolean.TRUE.equals(latestRevision.getPinned()), Boolean.TRUE.equals(noteEntity.getPinned()));
    }

    private NoteEntity getNoteByUser(Long noteId, Long userId) {
        NoteEntity noteEntity = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        if (noteEntity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
        }
        return noteEntity;
    }

    private NoteRevisionEntity getRevisionByUser(Long noteId, Long revisionId, Long userId) {
        NoteRevisionEntity revisionEntity = noteRevisionMapper.selectOne(new LambdaQueryWrapper<NoteRevisionEntity>()
                .eq(NoteRevisionEntity::getId, revisionId)
                .eq(NoteRevisionEntity::getNoteId, noteId)
                .eq(NoteRevisionEntity::getUserId, userId));
        if (revisionEntity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note revision does not exist");
        }
        return revisionEntity;
    }

    private Long resolveRestoredParentId(Long parentId, Long noteId, Long userId) {
        if (parentId == null || parentId <= 0 || parentId.equals(noteId)) {
            return null;
        }
        // The parent must still form a complete chain up to a root; a deleted
        // ancestor or a cycle makes the restore fall back to the root page.
        List<NoteEntity> chain = noteMapper.selectAncestors(userId, List.of(parentId), MAX_PARENT_DEPTH);
        boolean reachesRoot = false;
        for (NoteEntity node : chain) {
            if (node.getId().equals(noteId)) {
                return null;
            }
            if (node.getParentId() == null) {
                reachesRoot = true;
            }
        }
        return reachesRoot ? parentId : null;
    }

    private NoteRevisionResponse toRevisionResponse(NoteRevisionEntity entity) {
        return NoteRevisionResponse.builder()
                .id(entity.getId())
                .versionNo(entity.getVersionNo())
                .title(entity.getTitle())
                .excerpt(TextUtils.summarize(entity.getContentPlain(), 120))
                .createdAt(entity.getCreatedAt())
                .build();
    }

    private NoteRevisionResponse toRevisionDetail(NoteRevisionEntity entity) {
        return NoteRevisionResponse.builder()
                .id(entity.getId())
                .versionNo(entity.getVersionNo())
                .title(entity.getTitle())
                .excerpt(TextUtils.summarize(entity.getContentPlain(), 120))
                .contentMd(entity.getContentMd())
                .contentPlain(entity.getContentPlain())
                .parentId(entity.getParentId())
                .sortOrder(entity.getSortOrder())
                .pinned(entity.getPinned())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
