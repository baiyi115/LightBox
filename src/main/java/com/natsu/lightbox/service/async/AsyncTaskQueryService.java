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

    @Transactional
    public void retry(Long noteId, Long taskId) {
        Long userId = SecurityUtils.getCurrentUserId();
        NoteEntity note = noteMapper.selectById(noteId);
        if (note == null || note.getDeletedAt() != null || !userId.equals(note.getUserId()))
            throw new BusinessException(ResultCode.NOT_FOUND);
        int changed = asyncTaskMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<com.natsu.lightbox.entity.AsyncTaskEntity>()
            .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getId, taskId)
            .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getUserId, userId)
            .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getAggregateType, "NOTE")
            .eq(com.natsu.lightbox.entity.AsyncTaskEntity::getAggregateId, noteId)
            .in(com.natsu.lightbox.entity.AsyncTaskEntity::getTaskType, "AI_PIPELINE", "VECTOR_INDEX")
            .in(com.natsu.lightbox.entity.AsyncTaskEntity::getStatus, "DEAD", "RETRY_WAIT")
            .set(com.natsu.lightbox.entity.AsyncTaskEntity::getStatus, "PENDING")
            .set(com.natsu.lightbox.entity.AsyncTaskEntity::getFingerprint, null)
            .set(com.natsu.lightbox.entity.AsyncTaskEntity::getAttempts, 0)
            .set(com.natsu.lightbox.entity.AsyncTaskEntity::getLastError, null)
            .set(com.natsu.lightbox.entity.AsyncTaskEntity::getNextRunAt, java.time.LocalDateTime.now()));
        if (changed != 1) throw new BusinessException(ResultCode.CONFLICT, "任务当前无法重试，请刷新状态");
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
                .orderByDesc(com.natsu.lightbox.entity.AsyncTaskEntity::getId).last("LIMIT 30"))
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
