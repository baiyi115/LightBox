package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.time.Duration;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class NoteKeywordSearcher {

    static final int DB_LIKE_FALLBACK_MAX_PAGE_SIZE = 50;
    // The ngram parser cannot match keywords shorter than its token size (2);
    // those queries go straight to LIKE instead of an empty FULLTEXT result.
    static final int MIN_FULLTEXT_KEYWORD_LENGTH = 2;

    private final NoteMapper noteMapper;
    private final LightboxMetrics metrics;

    @Autowired
    public NoteKeywordSearcher(NoteMapper noteMapper,
                               @Autowired(required = false) LightboxMetrics metrics) {
        this.noteMapper = noteMapper;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        long startNanos = System.nanoTime();
        Long userId = SecurityUtils.getCurrentUserId();
        String keyword = request.getKeyword() == null ? "" : request.getKeyword().trim();

        PageResponse<NoteSearchResponse> response;
        if (keyword.length() < MIN_FULLTEXT_KEYWORD_LENGTH) {
            response = searchByDbLike(userId, request, keyword);
        } else {
            try {
                response = searchByFulltext(userId, request, keyword);
            } catch (Exception ex) {
                log.warn("FULLTEXT search unavailable, falling back to LIKE", ex);
                response = searchByDbLike(userId, request, keyword);
            }
        }
        metrics.recordSearchQueryTime(Duration.ofNanos(System.nanoTime() - startNanos));
        return response;
    }

    private PageResponse<NoteSearchResponse> searchByFulltext(Long userId,
                                                              NoteSearchRequest request,
                                                              String keyword) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByFulltext(userId, keyword, pageSize, offset);
        return PageResponse.<NoteSearchResponse>builder()
            .pageNum(request.getPageNum())
            .pageSize(pageSize)
            .total(noteMapper.countByFulltext(userId, keyword))
            .records(toResponses(entities))
            .build();
    }

    private PageResponse<NoteSearchResponse> searchByDbLike(Long userId,
                                                            NoteSearchRequest request,
                                                            String keyword) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByLike(userId, escapeLike(keyword), pageSize, offset);
        return PageResponse.<NoteSearchResponse>builder()
            .pageNum(request.getPageNum())
            .pageSize(pageSize)
            .total(noteMapper.countByLike(userId, escapeLike(keyword)))
            .records(toResponses(entities))
            .build();
    }

    private List<NoteSearchResponse> toResponses(List<NoteEntity> entities) {
        return entities.stream()
            .map(e -> NoteSearchResponse.builder()
                .noteId(e.getId())
                .title(e.getTitle())
                .highlight(TextUtils.summarize(e.getContentPlain(), 120))
                .build())
            .toList();
    }

    /**
     * LIKE keywords are interpolated into CONCAT('%', ?, '%') patterns; without
     * escaping, a keyword of "%"/"_" would match everything and distort counts.
     */
    static String escapeLike(String keyword) {
        return keyword
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    }
}
