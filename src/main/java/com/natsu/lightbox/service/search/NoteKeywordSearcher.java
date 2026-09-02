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
        PageResponse<NoteSearchResponse> response = searchByDbLike(request);
        metrics.recordSearchQueryTime(Duration.ofNanos(System.nanoTime() - startNanos));
        return response;
    }

    private PageResponse<NoteSearchResponse> searchByDbLike(NoteSearchRequest request) {
        Long userId = SecurityUtils.getCurrentUserId();
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByLike(userId, request.getKeyword(), pageSize, offset);
        List<NoteSearchResponse> records = entities.stream()
            .map(e -> NoteSearchResponse.builder()
                .noteId(e.getId())
                .title(e.getTitle())
                .highlight(TextUtils.summarize(e.getContentPlain(), 120))
                .build())
            .toList();
        return PageResponse.<NoteSearchResponse>builder()
            .pageNum(request.getPageNum())
            .pageSize(pageSize)
            .total(noteMapper.countByLike(userId, request.getKeyword()))
            .records(records)
            .build();
    }
}
