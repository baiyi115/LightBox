package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.search.NoteDocument;
import com.xxl.job.core.context.XxlJobHelper;
import com.xxl.job.core.handler.annotation.XxlJob;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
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
        int syncedCount = 0;
        int deletedCount = 0;

        for (NoteEntity note : notes) {
            if (note.getDeletedAt() != null) {
                noteSearchService.delete(note.getId(), note.getUserId());
                deletedCount++;
            } else {
                noteSearchService.sync(toDocument(note));
                syncedCount++;
            }
        }

        String message = fullSync
            ? "Full index sync completed, synced=" + syncedCount + ", deleted=" + deletedCount
            : "Recent index sync completed, minutes=" + windowMinutes + ", synced=" + syncedCount + ", deleted=" + deletedCount;
        log.info(message);
        XxlJobHelper.log(message);
        XxlJobHelper.handleSuccess(message);
    }

    @XxlJob("noteIndexCompensateJob")
    public void compensateIndex() {
        List<NoteEntity> allActiveNotes = noteMapper.selectList(
            new LambdaQueryWrapper<NoteEntity>()
                .isNull(NoteEntity::getDeletedAt)
                .orderByDesc(NoteEntity::getUpdatedAt, NoteEntity::getId));

        noteSearchService.syncBatch(allActiveNotes.stream().map(this::toDocument).toList());

        List<NoteEntity> deletedNotes = noteMapper.selectList(
            new LambdaQueryWrapper<NoteEntity>()
                .isNotNull(NoteEntity::getDeletedAt)
                .orderByDesc(NoteEntity::getId));

        int deletedFromIndex = 0;
        for (NoteEntity note : deletedNotes) {
            noteSearchService.delete(note.getId(), note.getUserId());
            deletedFromIndex++;
        }

        String message = "Index compensation completed, synced=" + allActiveNotes.size() + ", removedDeleted=" + deletedFromIndex;
        log.info(message);
        XxlJobHelper.log(message);
        XxlJobHelper.handleSuccess(message);
    }

    private List<NoteEntity> loadNotes(boolean fullSync, int windowMinutes) {
        LambdaQueryWrapper<NoteEntity> wrapper = new LambdaQueryWrapper<NoteEntity>()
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
