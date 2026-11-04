package com.natsu.lightbox.service.async;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.demo.DemoCapability;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class NoteAiCommandService {
    private final NoteMapper notes;
    private final AsyncTaskEnqueuer enqueuer;
    private final AsyncTaskQueryService tasks;
    private final DemoAccessPolicy policy;
    private final AiConfigService config;
    private final UserAiQuotaService quota;

    private NoteEntity requireNote(Long noteId) {
        policy.require(DemoCapability.NOTE_EDIT);
        if (policy.isIsolatedWorkspace())
            throw new BusinessException(ResultCode.FORBIDDEN, "演示工作区不生成后台 AI 任务");
        NoteEntity note = notes.selectById(noteId);
        if (note == null
                || note.getDeletedAt() != null
                || !SecurityUtils.getCurrentUserId().equals(note.getUserId()))
            throw new BusinessException(ResultCode.NOT_FOUND);
        if (!config.isAiEnabled()) throw new BusinessException(ResultCode.CONFLICT, "请先启用并配置 AI");
        return note;
    }

    /** One quota unit buys one summary call, queued without the edit debounce. */
    @Transactional
    public void regenerate(Long noteId) {
        NoteEntity note = requireNote(noteId);
        quota.consume(note.getUserId());
        enqueuer.enqueueSummaryNow(note);
    }

    @Transactional
    public void retry(Long noteId, Long taskId) {
        NoteEntity note = requireNote(noteId);
        tasks.retry(noteId, taskId);
        quota.consume(note.getUserId());
    }
}
