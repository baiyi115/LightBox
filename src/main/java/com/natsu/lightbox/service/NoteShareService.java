package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.UpdateNoteShareRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.NoteShareEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.mapper.NoteShareMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.NoteShareResponse;
import com.natsu.lightbox.vo.PublicNoteResponse;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NoteShareService {

    private final NoteShareMapper noteShareMapper;
    private final NoteMapper noteMapper;
    private final TagService tagService;

    public NoteShareService(NoteShareMapper noteShareMapper, NoteMapper noteMapper, TagService tagService) {
        this.noteShareMapper = noteShareMapper;
        this.noteMapper = noteMapper;
        this.tagService = tagService;
    }

    @Transactional(rollbackFor = Exception.class)
    public NoteShareResponse enableShare(Long noteId, UpdateNoteShareRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        getActiveNoteByUser(noteId, userId);

        NoteShareEntity share = findByNoteId(noteId, userId);
        LocalDateTime now = LocalDateTime.now();
        if (share == null) {
            share = new NoteShareEntity();
            share.setNoteId(noteId);
            share.setUserId(userId);
            share.setToken(generateToken());
            share.setCreatedAt(now);
        }
        share.setEnabled(true);
        LocalDateTime expiresAt = request == null ? null : request.getExpiresAt();
        if (expiresAt != null && !expiresAt.isAfter(now)) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Share expiry must be in the future");
        }
        share.setExpiresAt(expiresAt);
        share.setUpdatedAt(now);
        if (share.getId() == null) {
            noteShareMapper.insert(share);
        } else {
            noteShareMapper.updateById(share);
        }
        return toShareResponse(share);
    }

    public NoteShareResponse getShare(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getActiveNoteByUser(noteId, userId);
        return findShare(noteId, userId);
    }

    /**
     * Share state for a note whose ownership the caller has already verified.
     * The note detail read embeds this so the workspace does not need a second
     * round trip just to render the share button.
     */
    public NoteShareResponse findShare(Long noteId, Long userId) {
        NoteShareEntity share = findByNoteId(noteId, userId);
        if (share == null) {
            return NoteShareResponse.builder().noteId(noteId).enabled(false).build();
        }
        return toShareResponse(share);
    }

    @Transactional(rollbackFor = Exception.class)
    public void disableShare(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        getActiveNoteByUser(noteId, userId);
        disableShare(noteId, userId);
    }

    @Transactional(rollbackFor = Exception.class)
    public void disableShare(Long noteId, Long userId) {
        NoteShareEntity share = noteShareMapper.selectOne(new LambdaQueryWrapper<NoteShareEntity>()
                .eq(NoteShareEntity::getNoteId, noteId)
                .eq(NoteShareEntity::getUserId, userId));
        if (share == null || !Boolean.TRUE.equals(share.getEnabled())) {
            return;
        }
        share.setEnabled(false);
        share.setUpdatedAt(LocalDateTime.now());
        noteShareMapper.updateById(share);
    }

    public PublicNoteResponse getPublicNote(String token) {
        NoteShareEntity share = noteShareMapper.selectOne(new LambdaQueryWrapper<NoteShareEntity>()
                .eq(NoteShareEntity::getToken, token)
                .eq(NoteShareEntity::getEnabled, true));
        if (share == null || isExpired(share)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Share does not exist");
        }

        NoteEntity note = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, share.getNoteId())
                .eq(NoteEntity::getUserId, share.getUserId())
                .isNull(NoteEntity::getDeletedAt));
        if (note == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Share does not exist");
        }

        return PublicNoteResponse.builder()
                .id(note.getId())
                .title(note.getTitle())
                .icon(note.getIcon())
                .cover(note.getCover())
                .contentMd(note.getContentMd())
                .contentPlain(note.getContentPlain())
                .tags(tagService.listTagsByNoteId(note.getId()))
                .updatedAt(note.getUpdatedAt())
                .build();
    }

    private NoteEntity getActiveNoteByUser(Long noteId, Long userId) {
        NoteEntity note = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .isNull(NoteEntity::getDeletedAt));
        if (note == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Note does not exist");
        }
        return note;
    }

    private NoteShareEntity findByNoteId(Long noteId, Long userId) {
        return noteShareMapper.selectOne(new LambdaQueryWrapper<NoteShareEntity>()
                .eq(NoteShareEntity::getNoteId, noteId)
                .eq(NoteShareEntity::getUserId, userId));
    }

    private boolean isExpired(NoteShareEntity share) {
        return share.getExpiresAt() != null && share.getExpiresAt().isBefore(LocalDateTime.now());
    }

    private NoteShareResponse toShareResponse(NoteShareEntity share) {
        return NoteShareResponse.builder()
                .noteId(share.getNoteId())
                .token(share.getToken())
                .enabled(share.getEnabled())
                .expiresAt(share.getExpiresAt())
                .createdAt(share.getCreatedAt())
                .updatedAt(share.getUpdatedAt())
                .build();
    }

    private String generateToken() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
