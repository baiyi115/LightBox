package com.natsu.lightbox.service.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.vector.VectorSearchResult;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class NoteSearchService {

    /** References handed to the agent per search_notes call. */
    private static final int REFERENCE_LIMIT = 5;
    /** Upper bound for a single tool call; the agent's context budget still caps the payload. */
    private static final int MAX_REFERENCE_LIMIT = 20;

    private static final int REFERENCE_SNIPPET_LENGTH = 200;
    /** Cosine threshold below which a chunk is not worth citing. */
    private static final double VECTOR_MIN_SCORE = 0.35;

    private static final int RRF_K = 60;

    private final NoteKeywordSearcher keywordSearcher;
    private final NoteMapper noteMapper;
    private final VectorSearchService vectorSearchService;

    public NoteSearchService(
            NoteKeywordSearcher keywordSearcher, NoteMapper noteMapper, VectorSearchService vectorSearchService) {
        this.keywordSearcher = keywordSearcher;
        this.noteMapper = noteMapper;
        this.vectorSearchService = vectorSearchService;
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        return keywordSearcher.search(request);
    }

    /**
     * Hybrid recall for the agent's {@code search_notes} tool. FULLTEXT (ngram)
     * and vector candidates are ranked independently and fused with reciprocal
     * rank, so a note that both retrievers like outranks one that only a single
     * retriever found. Each leg degrades to an empty list on its own failure.
     */
    public List<AiSearchReference> searchReferences(String query, Long userId) {
        return searchReferences(query, userId, REFERENCE_LIMIT);
    }

    /**
     * Same hybrid recall with a caller-chosen result count. Summary questions
     * ("最近一周的会议纪要") need a wider net than a single-fact lookup: the
     * agent asks for more references instead of issuing the same search with
     * reworded keywords, which used to burn its whole tool-round budget.
     */
    public List<AiSearchReference> searchReferences(String query, Long userId, int limit) {
        int cappedLimit = Math.max(1, Math.min(limit, MAX_REFERENCE_LIMIT));
        if (!StringUtils.hasText(query) || userId == null) {
            return List.of();
        }
        String keyword = query.trim();
        List<AiSearchReference> lexical = recallLexical(userId, keyword, cappedLimit);
        List<AiSearchReference> semantic = recallVector(userId, keyword, cappedLimit);
        return fuseByRrf(cappedLimit, List.of(lexical, semantic));
    }

    private List<AiSearchReference> recallLexical(Long userId, String keyword, int limit) {
        List<NoteEntity> notes = null;
        if (keyword.length() >= NoteKeywordSearcher.MIN_FULLTEXT_KEYWORD_LENGTH) {
            try {
                notes = noteMapper.searchByFulltext(userId, keyword, limit, 0);
            } catch (Exception ex) {
                log.warn("FULLTEXT recall failed, falling back to LIKE", ex);
            }
        }
        if (notes == null) {
            try {
                notes = noteMapper.searchByLike(userId, NoteKeywordSearcher.escapeLike(keyword), limit, 0);
            } catch (Exception ex) {
                log.warn("LIKE recall failed", ex);
                return List.of();
            }
        }
        return notes.stream()
                .map(note -> new AiSearchReference(
                        note.getId(),
                        note.getTitle(),
                        TextUtils.summarize(note.getContentPlain(), REFERENCE_SNIPPET_LENGTH)))
                .toList();
    }

    private List<AiSearchReference> recallVector(Long userId, String query, int limit) {
        if (!vectorSearchService.isAvailable()) {
            return List.of();
        }
        try {
            List<VectorSearchResult> hits = vectorSearchService.search(userId, query, limit * 4, VECTOR_MIN_SCORE);
            if (hits.isEmpty()) {
                return List.of();
            }
            Map<Long, NoteEntity> notes = noteMapper
                    .selectList(new LambdaQueryWrapper<NoteEntity>()
                            .select(
                                    NoteEntity::getId,
                                    NoteEntity::getUserId,
                                    NoteEntity::getTitle,
                                    NoteEntity::getDeletedAt)
                            .eq(NoteEntity::getUserId, userId)
                            .isNull(NoteEntity::getDeletedAt)
                            .in(
                                    NoteEntity::getId,
                                    hits.stream()
                                            .map(VectorSearchResult::getNoteId)
                                            .collect(Collectors.toSet())))
                    .stream()
                    .collect(Collectors.toMap(NoteEntity::getId, Function.identity()));
            Map<Long, AiSearchReference> unique = new LinkedHashMap<>();
            for (VectorSearchResult hit : hits) {
                NoteEntity note = notes.get(hit.getNoteId());
                if (note == null || !Objects.equals(userId, note.getUserId()) || note.getDeletedAt() != null) {
                    continue;
                }
                unique.putIfAbsent(
                        note.getId(),
                        new AiSearchReference(
                                note.getId(),
                                note.getTitle(),
                                TextUtils.summarize(hit.getText(), REFERENCE_SNIPPET_LENGTH)));
                if (unique.size() >= limit) {
                    break;
                }
            }
            return new ArrayList<>(unique.values());
        } catch (Exception ex) {
            log.warn("Vector recall failed, using lexical results only", ex);
            return List.of();
        }
    }

    /** Reciprocal rank fusion: each list contributes 1 / (k + rank + 1) per document. */
    private static List<AiSearchReference> fuseByRrf(int limit, List<List<AiSearchReference>> rankedLists) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        Map<Long, AiSearchReference> byNote = new LinkedHashMap<>();
        for (List<AiSearchReference> ranked : rankedLists) {
            Map<Long, Boolean> seenInList = new LinkedHashMap<>();
            for (int rank = 0; rank < ranked.size(); rank++) {
                AiSearchReference reference = ranked.get(rank);
                if (seenInList.putIfAbsent(reference.noteId(), Boolean.TRUE) != null) {
                    continue;
                }
                scores.merge(reference.noteId(), 1.0 / (RRF_K + rank + 1), Double::sum);
                byNote.putIfAbsent(reference.noteId(), reference);
            }
        }
        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue(Comparator.reverseOrder()))
                .limit(limit)
                .map(entry -> byNote.get(entry.getKey()))
                .toList();
    }
}
