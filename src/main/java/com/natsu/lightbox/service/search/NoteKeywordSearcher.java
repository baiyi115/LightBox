package com.natsu.lightbox.service.search;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class NoteKeywordSearcher {

    static final int DB_LIKE_FALLBACK_MAX_PAGE_SIZE = 50;

    private final ElasticsearchOperations elasticsearchOperations;
    private final NoteMapper noteMapper;
    private final DemoAccessPolicy demoAccessPolicy;
    private final NoteSearchIndexOperations indexOperations;
    private final NoteSearchQuerySupport querySupport;

    public NoteKeywordSearcher(ElasticsearchOperations elasticsearchOperations,
                               NoteMapper noteMapper,
                               DemoAccessPolicy demoAccessPolicy,
                               NoteSearchIndexOperations indexOperations,
                               NoteSearchQuerySupport querySupport) {
        this.elasticsearchOperations = elasticsearchOperations;
        this.noteMapper = noteMapper;
        this.demoAccessPolicy = demoAccessPolicy;
        this.indexOperations = indexOperations;
        this.querySupport = querySupport;
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        if (demoAccessPolicy.isIsolatedWorkspace()) {
            return searchByDbLike(request);
        }
        try {
            indexOperations.ensureSearchAvailable();
        } catch (Exception ex) {
//            log.warn("ES is unavailable, falling back to database LIKE search");
            return searchByDbLike(request);
        }
        Long userId = SecurityUtils.getCurrentUserId();
        Pageable pageable = PageRequest.of(request.getPageNum() - 1, request.getPageSize());

        try {
            NativeQuery query = querySupport.buildSearchQuery(request.getKeyword(), userId, pageable);
            SearchHits<NoteDocument> searchHits = elasticsearchOperations.search(query, NoteDocument.class);
            List<NoteSearchResponse> records = searchHits.getSearchHits().stream()
                .map(querySupport::toResponse)
                .toList();

            return PageResponse.<NoteSearchResponse>builder()
                .pageNum(request.getPageNum())
                .pageSize(request.getPageSize())
                .total(searchHits.getTotalHits())
                .records(records)
                .build();
        } catch (Exception ex) {
            log.warn("ES search query failed, falling back to database LIKE search", ex);
            return searchByDbLike(request);
        }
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
