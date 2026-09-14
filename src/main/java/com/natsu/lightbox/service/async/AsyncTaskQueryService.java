package com.natsu.lightbox.service.async;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.AsyncTaskResponse;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side of the async task outbox: exposes per-note task status so the
 * frontend can show AI pipeline progress without polling internals.
 */
@Service
public class AsyncTaskQueryService {

    private final AsyncTaskMapper asyncTaskMapper;
    private final NoteMapper noteMapper;

    public AsyncTaskQueryService(AsyncTaskMapper asyncTaskMapper, NoteMapper noteMapper) {
        this.asyncTaskMapper = asyncTaskMapper;
        this.noteMapper = noteMapper;
    }

    @Transactional(readOnly = true)
    public List<AsyncTaskResponse> listTasksByNoteId(Long noteId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity note = noteMapper.selectById(noteId);
        if (note == null || !note.getUserId().equals(userId)) {
            // Same answer for "not found" and "someone else's note": the
            // task list must not leak note ownership.
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        return asyncTaskMapper.selectList(new LambdaQueryWrapper<com.natsu.lightbox.entity.AsyncTaskEntity>()
                .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getAggregateType, "NOTE")
                .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getAggregateId, noteId)
                .orderByDesc(com.natsu.lightbox.entity.AsyncTaskEntity::getId))
            .stream()
            .map(task -> AsyncTaskResponse.builder()
                .id(task.getId())
                .taskType(task.getTaskType())
                .status(task.getStatus())
                .attempts(task.getAttempts())
                .maxAttempts(task.getMaxAttempts())
                .nextRunAt(task.getNextRunAt())
                .lastError(task.getLastError())
                .createdAt(task.getCreatedAt())
                .updatedAt(task.getUpdatedAt())
                .build())
            .toList();
    }
}
