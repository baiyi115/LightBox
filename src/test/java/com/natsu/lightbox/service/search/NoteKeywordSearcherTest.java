package com.natsu.lightbox.service.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.NoteCacheService;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NoteKeywordSearcherTest {

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private LightboxMetrics metrics;

    @Mock
    private NoteCacheService cacheService;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, NoteEntity.class);
    }

    /** Runs the search loader, i.e. behaves like a cache miss. */
    @BeforeEach
    void passThroughCache() {
        lenient()
                .when(cacheService.<PageResponse<NoteSearchResponse>>getOrLoadNoteSearch(
                        any(), any(), anyInt(), anyInt(), anyBoolean(), any(), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(6)).get());
    }

    @Test
    void snippetShouldCenterOnTheFirstHitAndHighlightEveryMatch() {
        String plain = "a".repeat(200) + " Needle here, needle again " + "b".repeat(200);

        String snippet = NoteKeywordSearcher.snippet(plain, "needle", 60);

        assertThat(snippet).startsWith("...").endsWith("...");
        assertThat(snippet).contains("<em>Needle</em>").contains("<em>needle</em>");
        assertThat(snippet.length()).isLessThanOrEqualTo(60 + 6 + 18);
    }

    @Test
    void snippetShouldFallBackToSummaryWhenKeywordIsMissing() {
        String snippet = NoteKeywordSearcher.snippet("hello world", "absent", 140);

        assertThat(snippet).isEqualTo("hello world").doesNotContain("<em>");
    }

    @Test
    void searchShouldReturnPathIconAndKeywordCentredSnippet() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("release");
        NoteEntity hit = note(12L, "Release notes", 11L);
        hit.setIcon("🚀");
        hit.setContentPlain("a".repeat(200) + " release checklist " + "b".repeat(200));
        hit.setUpdatedAt(LocalDateTime.of(2026, 1, 2, 3, 4));
        NoteEntity guides = note(10L, "Guides", null);
        NoteEntity deploy = note(11L, "Deploy", 10L);

        when(noteMapper.searchByFulltext(eq(7L), any(), anyInt(), anyInt())).thenReturn(List.of(hit));
        when(noteMapper.selectAncestors(eq(7L), any(), anyInt())).thenReturn(List.of(deploy, guides));

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        NoteSearchResponse result = response.getRecords().get(0);
        assertThat(result.getPath()).isEqualTo("Guides / Deploy");
        assertThat(result.getIcon()).isEqualTo("🚀");
        assertThat(result.getUpdatedAt()).isEqualTo(LocalDateTime.of(2026, 1, 2, 3, 4));
        assertThat(result.getHighlight()).contains("<em>release</em>");
        verify(noteMapper, times(1)).selectAncestors(eq(7L), any(), anyInt());
        // One hit is a short first page, so the COUNT scan is skipped.
        assertThat(response.getTotal()).isEqualTo(1);
        verify(noteMapper, never()).countByFulltext(any(), any());
    }

    @Test
    void searchWithRootHitShouldNotQueryOtherNotesForItsPath() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("release");
        NoteEntity hit = note(12L, "Release notes", null);
        hit.setContentPlain("release checklist");
        when(noteMapper.searchByFulltext(eq(7L), any(), anyInt(), anyInt())).thenReturn(List.of(hit));

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        assertThat(response.getRecords().get(0).getPath()).isEmpty();
        verify(noteMapper, never()).selectAncestors(any(), any(), anyInt());
    }

    @Test
    void fullFirstPageShouldStillCountTheWholeResultSet() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("release");
        request.setPageNum(1);
        request.setPageSize(1);
        NoteEntity hit = note(12L, "Release notes", null);
        hit.setContentPlain("release checklist");
        when(noteMapper.searchByFulltext(eq(7L), any(), anyInt(), anyInt())).thenReturn(List.of(hit));
        when(noteMapper.countByFulltext(eq(7L), any())).thenReturn(42L);

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        assertThat(response.getTotal()).isEqualTo(42);
        verify(noteMapper, times(1)).countByFulltext(eq(7L), any());
    }

    @Test
    void searchWithoutTotalShouldSkipTheCountScan() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("release");
        request.setPageSize(1);
        request.setIncludeTotal(false);
        NoteEntity hit = note(12L, "Release notes", null);
        hit.setContentPlain("release checklist");
        when(noteMapper.searchByFulltext(eq(7L), any(), anyInt(), anyInt())).thenReturn(List.of(hit));

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        assertThat(response.getTotal()).isEqualTo(-1);
        assertThat(response.getRecords()).hasSize(1);
        verify(noteMapper, never()).countByFulltext(any(), any());
    }

    @Test
    void escapeLikeShouldNeutraliseWildcards() {
        assertThat(NoteKeywordSearcher.escapeLike("100%_a\\b")).isEqualTo("100\\%\\_a\\\\b");
    }

    @Test
    void oversizedPageNumberShouldBeClampedBeforeTheOffsetIsComputed() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("a"); // shorter than the FULLTEXT minimum -> LIKE path
        request.setPageNum(Integer.MAX_VALUE);
        request.setPageSize(10);
        request.setIncludeTotal(false);
        // Clamped to MAX_PAGE_NUM, so the offset is (1000 - 1) * 10 instead of
        // overflowing into a negative LIMIT value.
        when(noteMapper.searchByLike(eq(7L), any(), eq(10), eq(9990))).thenReturn(List.of());

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        assertThat(response.getPageNum()).isEqualTo(NoteKeywordSearcher.MAX_PAGE_NUM);
        verify(cacheService)
                .getOrLoadNoteSearch(
                        eq(7L), any(), eq(NoteKeywordSearcher.MAX_PAGE_NUM), eq(10), eq(false), any(), any());
    }

    @Test
    void oversizedPageSizeShouldBeClampedToTheSearchCap() {
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("a");
        request.setPageSize(Integer.MAX_VALUE);
        request.setIncludeTotal(false);
        when(noteMapper.searchByLike(eq(7L), any(), eq(NoteKeywordSearcher.DB_LIKE_FALLBACK_MAX_PAGE_SIZE), eq(0)))
                .thenReturn(List.of());

        PageResponse<NoteSearchResponse> response;
        try (var security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(7L);
            response = new NoteKeywordSearcher(noteMapper, metrics, cacheService).search(request);
        }

        assertThat(response.getPageSize()).isEqualTo(NoteKeywordSearcher.DB_LIKE_FALLBACK_MAX_PAGE_SIZE);
    }

    private static NoteEntity note(Long id, String title, Long parentId) {
        NoteEntity note = new NoteEntity();
        note.setId(id);
        note.setTitle(title);
        note.setParentId(parentId);
        return note;
    }
}
