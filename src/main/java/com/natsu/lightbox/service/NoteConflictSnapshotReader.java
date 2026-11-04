package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.vo.NoteConflictResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads the latest committed note state in an independent transaction so that
 * conflict payloads reflect the row that won the race, not the caller's stale
 * REPEATABLE READ snapshot. Safe to call after a failed CAS update: the losing
 * transaction holds no locks on the note row.
 */
@Service
@RequiredArgsConstructor
public class NoteConflictSnapshotReader {

    private final NoteMapper noteMapper;

    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public NoteConflictResponse read(Long noteId, Long userId) {
        NoteEntity noteEntity = noteMapper.selectOne(new LambdaQueryWrapper<NoteEntity>()
                .eq(NoteEntity::getId, noteId)
                .eq(NoteEntity::getUserId, userId)
                .select(NoteEntity::getVersion, NoteEntity::getUpdatedAt));
        if (noteEntity == null) {
            return NoteConflictResponse.builder().build();
        }
        return NoteConflictResponse.builder()
                .version(noteEntity.getVersion())
                .updatedAt(noteEntity.getUpdatedAt())
                .build();
    }
}
