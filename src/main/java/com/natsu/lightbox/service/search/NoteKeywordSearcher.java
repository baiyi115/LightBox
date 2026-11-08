package com.natsu.lightbox.service.search;

import com.fasterxml.jackson.core.type.TypeReference;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.NoteCacheService;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Slf4j
@Component
public class NoteKeywordSearcher {

    static final int DB_LIKE_FALLBACK_MAX_PAGE_SIZE = 50;
    // The ngram parser cannot match keywords shorter than its token size (2);
    // those queries go straight to LIKE instead of an empty FULLTEXT result.
    static final int MIN_FULLTEXT_KEYWORD_LENGTH = 2;
    static final int SNIPPET_LENGTH = 140;
    private static final int MAX_PATH_DEPTH = 32;
    private static final TypeReference<PageResponse<NoteSearchResponse>> SEARCH_PAGE_TYPE =
            new TypeReference<>() {};

    private final NoteMapper noteMapper;
    private final LightboxMetrics metrics;
    private final NoteCacheService cacheService;

    public NoteKeywordSearcher(
            NoteMapper noteMapper, LightboxMetrics metrics, NoteCacheService cacheService) {
        this.noteMapper = noteMapper;
        this.metrics = metrics;
        this.cacheService = cacheService;
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        long startNanos = System.nanoTime();
        Long userId = SecurityUtils.getCurrentUserId();
        String keyword =
                request.getKeyword() == null ? "" : request.getKeyword().trim();
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);

        PageResponse<NoteSearchResponse> response = cacheService.getOrLoadNoteSearch(
                userId,
                keyword,
                request.getPageNum(),
                pageSize,
                request.isIncludeTotal(),
                SEARCH_PAGE_TYPE,
                () -> runSearch(userId, request, keyword));
        metrics.recordSearchQueryTime(Duration.ofNanos(System.nanoTime() - startNanos));
        return response;
    }

    private PageResponse<NoteSearchResponse> runSearch(Long userId, NoteSearchRequest request, String keyword) {
        if (keyword.length() < MIN_FULLTEXT_KEYWORD_LENGTH) {
            return searchByDbLike(userId, request, keyword);
        }
        try {
            return searchByFulltext(userId, request, keyword);
        } catch (Exception ex) {
            log.warn("FULLTEXT search unavailable, falling back to LIKE", ex);
            return searchByDbLike(userId, request, keyword);
        }
    }

    private PageResponse<NoteSearchResponse> searchByFulltext(Long userId, NoteSearchRequest request, String keyword) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByFulltext(userId, keyword, pageSize, offset);
        return PageResponse.<NoteSearchResponse>builder()
                .pageNum(request.getPageNum())
                .pageSize(pageSize)
                .total(totalOf(request, entities, () -> noteMapper.countByFulltext(userId, keyword)))
                .records(toResponses(userId, entities, keyword))
                .build();
    }

    private PageResponse<NoteSearchResponse> searchByDbLike(Long userId, NoteSearchRequest request, String keyword) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByLike(userId, escapeLike(keyword), pageSize, offset);
        return PageResponse.<NoteSearchResponse>builder()
                .pageNum(request.getPageNum())
                .pageSize(pageSize)
                .total(totalOf(request, entities, () -> noteMapper.countByLike(userId, escapeLike(keyword))))
                .records(toResponses(userId, entities, keyword))
                .build();
    }

    /**
     * A first page that came back short is the whole result set, so the COUNT
     * scan (a second pass over every match) can be skipped and its exact value
     * is the row count. A caller that only renders one page asks for no total;
     * any other page needs the real number for its pager.
     */
    private static long totalOf(NoteSearchRequest request, List<NoteEntity> entities, LongSupplier counter) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        if (request.getPageNum() == 1 && entities.size() < pageSize) {
            return entities.size();
        }
        return request.isIncludeTotal() ? counter.getAsLong() : -1L;
    }

    private List<NoteSearchResponse> toResponses(Long userId, List<NoteEntity> entities, String keyword) {
        if (entities.isEmpty()) {
            return List.of();
        }
        Map<Long, NoteEntity> hierarchy = loadHierarchy(userId, entities);
        return entities.stream()
                .map(e -> NoteSearchResponse.builder()
                        .noteId(e.getId())
                        .title(e.getTitle())
                        .icon(e.getIcon())
                        .highlight(snippet(e.getContentPlain(), keyword, SNIPPET_LENGTH))
                        .path(pathOf(e, hierarchy))
                        .updatedAt(e.getUpdatedAt())
                        .build())
                .toList();
    }

    /** Ancestors of the current page of results, in one recursive query. */
    private Map<Long, NoteEntity> loadHierarchy(Long userId, List<NoteEntity> hits) {
        Map<Long, NoteEntity> byId = new HashMap<>();
        Set<Long> missing = new HashSet<>();
        for (NoteEntity hit : hits) {
            byId.put(hit.getId(), hit);
            if (hit.getParentId() != null) {
                missing.add(hit.getParentId());
            }
        }
        missing.removeAll(byId.keySet());
        if (missing.isEmpty()) {
            return byId;
        }
        for (NoteEntity ancestor : noteMapper.selectAncestors(userId, missing, MAX_PATH_DEPTH)) {
            byId.putIfAbsent(ancestor.getId(), ancestor);
        }
        return byId;
    }

    private static String pathOf(NoteEntity note, Map<Long, NoteEntity> hierarchy) {
        List<String> titles = new ArrayList<>();
        Long parentId = note.getParentId();
        for (int depth = 0; parentId != null && depth < MAX_PATH_DEPTH; depth++) {
            NoteEntity parent = hierarchy.get(parentId);
            if (parent == null) {
                break;
            }
            String title = StringUtils.hasText(parent.getTitle()) ? parent.getTitle() : "未命名页面";
            titles.add(title);
            parentId = parent.getParentId();
        }
        Collections.reverse(titles);
        return String.join(" / ", titles);
    }

    /**
     * A snippet around the first hit rather than the first N characters: the
     * match must stay visible after the excerpt is clamped.
     */
    static String snippet(String plain, String keyword, int maxLength) {
        if (!StringUtils.hasText(plain)) {
            return "";
        }
        String normalized = plain.replace('\n', ' ');
        if (!StringUtils.hasText(keyword)) {
            return TextUtils.summarize(normalized, maxLength);
        }
        int hit = indexOfIgnoreCase(normalized, keyword);
        if (hit < 0) {
            return TextUtils.summarize(normalized, maxLength);
        }
        if (normalized.length() <= maxLength) {
            return highlight(normalized, keyword);
        }
        int start = Math.max(0, hit - maxLength / 3);
        int end = Math.min(normalized.length(), start + maxLength);
        start = Math.max(0, end - maxLength);
        String prefix = start > 0 ? "..." : "";
        String suffix = end < normalized.length() ? "..." : "";
        return prefix + highlight(normalized.substring(start, end), keyword) + suffix;
    }

    private static String highlight(String text, String keyword) {
        if (text.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 16);
        int cursor = 0;
        int index = indexOfIgnoreCase(text, keyword, cursor);
        while (index >= 0) {
            out.append(text, cursor, index).append("<em>");
            int end = index + keyword.length();
            out.append(text, index, end).append("</em>");
            cursor = end;
            index = indexOfIgnoreCase(text, keyword, cursor);
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private static int indexOfIgnoreCase(String text, String keyword) {
        return indexOfIgnoreCase(text, keyword, 0);
    }

    private static int indexOfIgnoreCase(String text, String keyword, int from) {
        if (keyword == null || keyword.isEmpty() || from >= text.length()) {
            return -1;
        }
        int limit = text.length() - keyword.length();
        for (int i = Math.max(0, from); i <= limit; i++) {
            if (text.regionMatches(true, i, keyword, 0, keyword.length())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * LIKE keywords are interpolated into CONCAT('%', ?, '%') patterns; without
     * escaping, a keyword of "%"/"_" would match everything and distort counts.
     */
    static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
