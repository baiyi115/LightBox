package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.search.NoteDocument;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@ConditionalOnProperty(prefix = "lightbox.xxl-job", name = "enabled", havingValue = "true")
public class NoteIndexJob {

    private final NoteMapper noteMapper;
    private final NoteSearchService noteSearchService;

    public NoteIndexJob(NoteMapper noteMapper, NoteSearchService noteSearchService) {
        this.noteMapper = noteMapper;
        this.noteSearchService = noteSearchService;
    }

    @XxlJob("noteIndexSyncJob")
    public void syncRecentNotes() {
        String jobParam = XxlJobHelper.getJobParam();
        boolean fullSync = "full".equalsIgnoreCase(jobParam);
        int windowMinutes = parseWindowMinutes(jobParam);

        List<NoteEntity> notes = loadNotes(fullSync, windowMinutes);
        noteSearchService.syncBatch(notes.stream().map(this::toDocument).toList());

        String message = fullSync
            ? "Full note index sync completed, total=" + notes.size()
            : "Recent note index sync completed, minutes=" + windowMinutes + ", total=" + notes.size();
        XxlJobHelper.log(message);
        XxlJobHelper.handleSuccess(message);
    }

    private List<NoteEntity> loadNotes(boolean fullSync, int windowMinutes) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
            .isNull(NoteEntity::getDeletedAt)
            .orderByDesc(NoteEntity::getUpdatedAt, NoteEntity::getId);
        if (!fullSync) {
            wrapper.ge(NoteEntity::getUpdatedAt, LocalDateTime.now().minusMinutes(windowMinutes));
        }
        return noteMapper.selectList(wrapper);
    }

    private int parseWindowMinutes(String jobParam) {
        if (!StringUtils.hasText(jobParam) || "full".equalsIgnoreCase(jobParam)) {
            return 60;
        }
        try {
            return Math.max(1, Integer.parseInt(jobParam.trim()));
        } catch (NumberFormatException ex) {
            return 60;
        }
    }

    private NoteDocument toDocument(NoteEntity noteEntity) {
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
