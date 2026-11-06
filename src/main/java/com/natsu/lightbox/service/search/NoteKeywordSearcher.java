package com.natsu.lightbox.service.search;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.TextUtils;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private final NoteMapper noteMapper;
    private final LightboxMetrics metrics;

    public NoteKeywordSearcher(NoteMapper noteMapper, LightboxMetrics metrics) {
        this.noteMapper = noteMapper;
        this.metrics = metrics;
    }

    public PageResponse<NoteSearchResponse> search(NoteSearchRequest request) {
        long startNanos = System.nanoTime();
        Long userId = SecurityUtils.getCurrentUserId();
        String keyword =
                request.getKeyword() == null ? "" : request.getKeyword().trim();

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

    private PageResponse<NoteSearchResponse> searchByFulltext(Long userId, NoteSearchRequest request, String keyword) {
        int pageSize = Math.min(request.getPageSize(), DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
        int offset = (request.getPageNum() - 1) * pageSize;
        List<NoteEntity> entities = noteMapper.searchByFulltext(userId, keyword, pageSize, offset);
        return PageResponse.<NoteSearchResponse>builder()
                .pageNum(request.getPageNum())
                .pageSize(pageSize)
                .total(noteMapper.countByFulltext(userId, keyword))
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
                .total(noteMapper.countByLike(userId, escapeLike(keyword)))
                .records(toResponses(userId, entities, keyword))
                .build();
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

    /** Load only ancestors of the current page of results, one query per tree level. */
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
        for (int depth = 0; depth < MAX_PATH_DEPTH && !missing.isEmpty(); depth++) {
            List<NoteEntity> parents = noteMapper.selectList(new LambdaQueryWrapper<NoteEntity>()
                    .select(NoteEntity::getId, NoteEntity::getParentId, NoteEntity::getTitle)
                    .eq(NoteEntity::getUserId, userId)
                    .isNull(NoteEntity::getDeletedAt)
                    .in(NoteEntity::getId, missing));
            missing.clear();
            for (NoteEntity parent : parents) {
                if (byId.putIfAbsent(parent.getId(), parent) == null && parent.getParentId() != null) {
                    missing.add(parent.getParentId());
                }
            }
            missing.removeAll(byId.keySet());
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
