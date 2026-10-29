package com.natsu.lightbox.service.search.vector;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.EmbeddingClient;
import com.natsu.lightbox.service.async.*;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
@RequiredArgsConstructor
public class VectorIndexMaintenance {
    private final NoteMapper notes;
    private final AsyncTaskMapper tasks;
    private final AsyncTaskEnqueuer enqueuer;
    private final VectorSearchService vectors;
    private final EmbeddingClient embeddings;

    @Transactional
    public Map<String, Object> rebuild(long afterId) {
        if (!vectors.isAvailable())
            throw new com.natsu.lightbox.common.exception.BusinessException(
                    com.natsu.lightbox.common.ResultCode.BAD_REQUEST, "请先启用并配置 Embedding");
        var batch =
                notes.selectList(
                        new LambdaQueryWrapper<NoteEntity>()
                                .isNull(NoteEntity::getDeletedAt)
                                .notInSql(NoteEntity::getUserId, "SELECT user_id FROM demo_session")
                                .gt(NoteEntity::getId, afterId)
                                .orderByAsc(NoteEntity::getId)
                                .last("LIMIT 200"));
        for (var note : batch)
            enqueuer.enqueue(
                    AsyncTaskType.VECTOR_INDEX,
                    "NOTE",
                    note.getId(),
                    note.getUserId(),
                    "{}",
                    embeddings.indexSignature());
        return Map.of(
                "queued",
                batch.size(),
                "hasMore",
                batch.size() == 200,
                "nextCursor",
                batch.isEmpty() ? afterId : batch.get(batch.size() - 1).getId());
    }

    public Map<String, Object> status() {
        long total =
                notes.selectCount(
                        new LambdaQueryWrapper<NoteEntity>()
                                .isNull(NoteEntity::getDeletedAt)
                                .notInSql(
                                        NoteEntity::getUserId, "SELECT user_id FROM demo_session"));
        var byStatus =
                tasks.selectMaps(
                        new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<
                                        AsyncTaskEntity>()
                                .select("status", "COUNT(*) AS task_count")
                                .eq("task_type", "VECTOR_INDEX")
                                .eq("fingerprint", embeddings.indexSignature())
                                .groupBy("status"));
        var sample =
                notes.selectList(
                        new LambdaQueryWrapper<NoteEntity>()
                                .isNull(NoteEntity::getDeletedAt)
                                .notInSql(NoteEntity::getUserId, "SELECT user_id FROM demo_session")
                                .orderByAsc(NoteEntity::getId)
                                .last("LIMIT 200"));
        long indexed = sample.stream().filter(vectors::isIndexed).count();
        return Map.of(
                "sampledNotes",
                sample.size(),
                "sampledIndexed",
                indexed,
                "sampledMissingOrStale",
                sample.size() - indexed,
                "available",
                vectors.isAvailable(),
                "modelSignature",
                Objects.toString(embeddings.indexSignature(), ""),
                "totalNotes",
                total,
                "tasks",
                byStatus == null ? List.of() : byStatus);
    }
}
