package com.natsu.lightbox.service.async;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.AsyncTaskResponse;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side of the async task outbox: exposes per-note task status so the
 * frontend can show note AI task progress without polling internals.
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
        int changed = asyncTaskMapper.update(
                null,
                new LambdaUpdateWrapper<AsyncTaskEntity>()
                        .eq(AsyncTaskEntity::getId, taskId)
                        .eq(AsyncTaskEntity::getUserId, userId)
                        .eq(AsyncTaskEntity::getAggregateType, "NOTE")
                        .eq(AsyncTaskEntity::getAggregateId, noteId)
                        .in(AsyncTaskEntity::getTaskType, AsyncTaskType.USER_RETRYABLE)
                        .in(AsyncTaskEntity::getStatus, AsyncTaskStatus.DEAD.name(), AsyncTaskStatus.RETRY_WAIT.name())
                        .set(AsyncTaskEntity::getStatus, AsyncTaskStatus.PENDING.name())
                        // A retry runs against whatever the note holds now.
                        .set(AsyncTaskEntity::getFingerprint, null)
                        .set(AsyncTaskEntity::getAttempts, 0)
                        .set(AsyncTaskEntity::getLastError, null)
                        .set(AsyncTaskEntity::getNextRunAt, LocalDateTime.now()));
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
        return asyncTaskMapper
                .selectList(new LambdaQueryWrapper<AsyncTaskEntity>()
                        .eq(AsyncTaskEntity::getAggregateType, "NOTE")
                        .eq(AsyncTaskEntity::getAggregateId, noteId)
                        .orderByDesc(AsyncTaskEntity::getId)
                        .last("LIMIT 30"))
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
