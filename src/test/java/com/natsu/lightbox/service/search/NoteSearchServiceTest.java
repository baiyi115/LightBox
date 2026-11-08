package com.natsu.lightbox.service.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.NoteCacheService;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.vector.VectorSearchResult;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.util.List;
import java.util.function.Supplier;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class NoteSearchServiceTest {

    @Mock
    private NoteMapper noteMapper;

    @Mock
    private VectorSearchService vectorSearchService;

    @Mock
    private NoteCacheService cacheService;

    private NoteSearchService noteSearchService;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), NoteEntity.class);
    }

    @BeforeEach
    void setUp() {
        lenient()
                .when(cacheService.<PageResponse<NoteSearchResponse>>getOrLoadNoteSearch(
                        any(), any(), anyInt(), anyInt(), anyBoolean(), any(), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(6)).get());
        NoteKeywordSearcher keywordSearcher =
                new NoteKeywordSearcher(noteMapper, new LightboxMetrics(null), cacheService);
        noteSearchService = new NoteSearchService(keywordSearcher, noteMapper, vectorSearchService);
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void searchShouldQueryFulltextAndReturnPage() {
        NoteEntity note = note(100L, "JWT");
        when(noteMapper.searchByFulltext(1L, "jwt", 10, 20)).thenReturn(List.of(note));
        when(noteMapper.countByFulltext(1L, "jwt")).thenReturn(25L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(3);
        request.setPageSize(10);

        var response = noteSearchService.search(request);

        assertThat(response.getPageNum()).isEqualTo(3);
        assertThat(response.getPageSize()).isEqualTo(10);
        assertThat(response.getTotal()).isEqualTo(25L);
        assertThat(response.getRecords())
                .extracting(NoteSearchResponse::getNoteId)
                .containsExactly(100L);
    }

    @Test
    void searchShouldFallBackToLikeWhenFulltextIsUnavailable() {
        NoteEntity note = note(100L, "JWT");
        when(noteMapper.searchByFulltext(eq(1L), eq("jwt"), anyInt(), anyInt()))
                .thenThrow(new RuntimeException("FULLTEXT index missing"));
        when(noteMapper.searchByLike(1L, "jwt", 10, 20)).thenReturn(List.of(note));
        when(noteMapper.countByLike(1L, "jwt")).thenReturn(1L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(3);
        request.setPageSize(10);

        var response = noteSearchService.search(request);

        assertThat(response.getTotal()).isEqualTo(1L);
        assertThat(response.getRecords())
                .extracting(NoteSearchResponse::getNoteId)
                .containsExactly(100L);
    }

    @Test
    void searchShouldUseLikeDirectlyForShortKeywords() {
        when(noteMapper.searchByLike(1L, "a", 10, 0)).thenReturn(List.of());
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("a");
        request.setPageNum(1);
        request.setPageSize(10);

        noteSearchService.search(request);

        verify(noteMapper, never()).searchByFulltext(any(), any(), anyInt(), anyInt());
    }

    @Test
    void searchReferencesShouldRecallLexically() {
        when(noteMapper.searchByFulltext(1L, "roadmap", 5, 0)).thenReturn(List.of(note(100L, "Roadmap")));
        when(vectorSearchService.isAvailable()).thenReturn(false);

        List<AiSearchReference> references = noteSearchService.searchReferences(" roadmap ", 1L);

        assertThat(references).extracting(AiSearchReference::noteId).containsExactly(100L);
        assertThat(references.get(0).excerpt()).contains("Deployment plan");
    }

    @Test
    void searchReferencesShouldFuseLexicalAndVectorRanks() {
        when(noteMapper.searchByFulltext(1L, "roadmap", 5, 0))
                .thenReturn(List.of(note(100L, "Roadmap"), note(101L, "Release plan")));
        when(vectorSearchService.isAvailable()).thenReturn(true);
        when(vectorSearchService.search(1L, "roadmap", 20, 0.35))
                .thenReturn(List.of(
                        VectorSearchResult.builder()
                                .noteId(101L)
                                .chunkIndex(0)
                                .title("Release plan")
                                .text("semantic hit")
                                .score(0.9)
                                .build(),
                        VectorSearchResult.builder()
                                .noteId(102L)
                                .chunkIndex(0)
                                .title("Draft")
                                .text("other")
                                .score(0.7)
                                .build()));
        NoteEntity both = note(101L, "Release plan");
        NoteEntity semanticOnly = note(102L, "Draft");
        when(noteMapper.selectList(any())).thenReturn(List.of(both, semanticOnly));

        List<AiSearchReference> references = noteSearchService.searchReferences("roadmap", 1L);

        // 101 appears in both lists, so reciprocal rank puts it first. A note both
        // retrievers found keeps the lexical excerpt, which covers more of the note.
        assertThat(references).extracting(AiSearchReference::noteId).containsExactly(101L, 100L, 102L);
        assertThat(references.get(0).excerpt()).contains("Deployment plan");
        assertThat(references.get(2).excerpt()).contains("other");
        ArgumentCaptor<LambdaQueryWrapper<NoteEntity>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(noteMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSelect())
                .contains("id", "user_id", "title", "deleted_at")
                .doesNotContain("content_plain", "content_md");
        assertThat(query.getValue().getSqlSegment()).contains("user_id", "deleted_at");
    }

    @Test
    void searchReferencesShouldSkipVectorHitsOwnedByAnotherUserOrDeleted() {
        when(noteMapper.searchByFulltext(1L, "roadmap", 5, 0)).thenReturn(List.of());
        when(vectorSearchService.isAvailable()).thenReturn(true);
        when(vectorSearchService.search(1L, "roadmap", 20, 0.35))
                .thenReturn(List.of(
                        VectorSearchResult.builder()
                                .noteId(200L)
                                .title("Foreign")
                                .text("x")
                                .score(0.9)
                                .build(),
                        VectorSearchResult.builder()
                                .noteId(201L)
                                .title("Deleted")
                                .text("y")
                                .score(0.8)
                                .build()));
        NoteEntity foreign = note(200L, "Foreign");
        foreign.setUserId(2L);
        NoteEntity deleted = note(201L, "Deleted");
        deleted.setDeletedAt(java.time.LocalDateTime.now());
        when(noteMapper.selectList(any())).thenReturn(List.of(foreign, deleted));

        assertThat(noteSearchService.searchReferences("roadmap", 1L)).isEmpty();
    }

    private static NoteEntity note(Long id, String title) {
        NoteEntity note = new NoteEntity();
        note.setId(id);
        note.setUserId(1L);
        note.setTitle(title);
        note.setContentPlain("Deployment plan");
        return note;
    }
}
