package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.search.NoteSearchDocuments;
import com.natsu.lightbox.vo.SearchIndexRepairResponse;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class SearchIndexMaintenanceService {

    private final NoteMapper noteMapper;
    private final NoteSearchService noteSearchService;
    private final AIPipelineService aiPipelineService;
    private final EmbeddingService embeddingService;

    public SearchIndexMaintenanceService(NoteMapper noteMapper,
                                         NoteSearchService noteSearchService,
                                         AIPipelineService aiPipelineService,
                                         EmbeddingService embeddingService) {
        this.noteMapper = noteMapper;
        this.noteSearchService = noteSearchService;
        this.aiPipelineService = aiPipelineService;
        this.embeddingService = embeddingService;
    }

    public SearchIndexRepairResponse repairUserIndex(Long userId, boolean rebuildAiIndex) {
        List<NoteEntity> activeNotes = loadActiveNotes(userId);
        noteSearchService.syncBatch(activeNotes.stream().map(NoteSearchDocuments::from).toList());

        List<NoteEntity> deletedNotes = loadDeletedNotes(userId);
        for (NoteEntity note : deletedNotes) {
            noteSearchService.delete(note.getId(), userId);
            embeddingService.deleteChunks(note.getId(), userId);
        }

        int queuedAiNotes = 0;
        if (rebuildAiIndex) {
            for (NoteEntity note : activeNotes) {
                aiPipelineService.afterNoteSaved(note);
                queuedAiNotes++;
            }
        }

        return SearchIndexRepairResponse.builder()
            .indexedNotes(activeNotes.size())
            .removedDeletedNotes(deletedNotes.size())
            .aiPipelineQueuedNotes(queuedAiNotes)
            .aiRebuildRequested(rebuildAiIndex)
            .build();
    }

    private List<NoteEntity> loadActiveNotes(Long userId) {
        return noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNull(NoteEntity::getDeletedAt)
            .orderByDesc(NoteEntity::getUpdatedAt, NoteEntity::getId));
    }

    private List<NoteEntity> loadDeletedNotes(Long userId) {
        return noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
            .eq(NoteEntity::getUserId, userId)
            .isNotNull(NoteEntity::getDeletedAt)
            .orderByDesc(NoteEntity::getId));
    }
}
