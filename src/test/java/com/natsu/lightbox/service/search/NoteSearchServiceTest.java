package com.natsu.lightbox.service.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.dto.NoteSearchRequest;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import com.natsu.lightbox.vo.NoteSearchResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class NoteSearchServiceTest {

    @Mock
    private AiClient aiClient;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private NoteMapper noteMapper;
    @Mock
    private DemoAccessPolicy demoAccessPolicy;
    @Mock
    private AiSearchCacheService aiSearchCacheService;

    private NoteSearchService noteSearchService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AiProperties aiProperties = new AiProperties();

    @BeforeEach
    void setUp() {
        aiProperties.setAnswerCacheTtl(Duration.ofMinutes(5));
        Executor directExecutor = Runnable::run;
        NoteKeywordSearcher keywordSearcher = new NoteKeywordSearcher(
            noteMapper, new com.natsu.lightbox.common.metrics.LightboxMetrics(null));
        NoteAiAnswerService aiAnswerService = new NoteAiAnswerService(
            aiClient, directExecutor, stringRedisTemplate, objectMapper, aiProperties,
            noteMapper, demoAccessPolicy, aiSearchCacheService);
        noteSearchService = new NoteSearchService(keywordSearcher, aiAnswerService);
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void searchShouldQueryFulltextAndReturnPage() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setTitle("JWT");
        note.setContentPlain("JWT token flow");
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
        assertThat(response.getRecords()).extracting(NoteSearchResponse::getNoteId).containsExactly(100L);
    }

    @Test
    void searchShouldFallBackToLikeWhenFulltextIsUnavailable() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setTitle("JWT");
        note.setContentPlain("JWT token flow");
        when(noteMapper.searchByFulltext(eq(1L), eq("jwt"), any(Integer.class), any(Integer.class)))
            .thenThrow(new RuntimeException("FULLTEXT index missing"));
        when(noteMapper.searchByLike(1L, "jwt", 10, 20)).thenReturn(List.of(note));
        when(noteMapper.countByLike(1L, "jwt")).thenReturn(1L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(3);
        request.setPageSize(10);

        var response = noteSearchService.search(request);

        assertThat(response.getTotal()).isEqualTo(1L);
        assertThat(response.getRecords()).extracting(NoteSearchResponse::getNoteId).containsExactly(100L);
    }

    @Test
    void searchShouldUseLikeDirectlyForShortKeywords() {
        when(noteMapper.searchByLike(1L, "a", 10, 0)).thenReturn(List.of());
        when(noteMapper.countByLike(1L, "a")).thenReturn(0L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("a");
        request.setPageNum(1);
        request.setPageSize(10);

        noteSearchService.search(request);

        verify(noteMapper, org.mockito.Mockito.never()).searchByFulltext(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void searchNotesShouldRecallReferencesByDatabaseLike() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setTitle("Roadmap");
        note.setContentPlain("Deployment plan");
        when(noteMapper.searchByFulltext(1L, "roadmap", 5, 0)).thenReturn(List.of(note));

        List<AiSearchReference> references = noteSearchService.searchNotes("roadmap", 1L);

        assertThat(references).extracting(AiSearchReference::noteId).containsExactly(100L);
    }

    @Test
    void askShouldBuildAnswerWithDatabaseReferences() {
        NoteEntity note = new NoteEntity();
        note.setId(100L);
        note.setTitle("JWT");
        note.setContentPlain("JWT token flow");
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(any())).thenReturn(null);
        when(aiSearchCacheService.getSearchCacheVersion(1L)).thenReturn("0");
        when(noteMapper.searchByFulltext(1L, "How is JWT used?", 5, 0)).thenReturn(List.of(note));
        when(aiClient.expandSearchKeywords("How is JWT used?")).thenReturn(List.of("token"));
        when(aiClient.extractSearchTopics("How is JWT used?")).thenReturn(List.of());
        when(noteMapper.searchByFulltext(1L, "token", 3, 0)).thenReturn(List.of());
        when(aiClient.answerQuestion(eq("How is JWT used?"), any()))
            .thenReturn("JWT authentication is described in [100].");
        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used?");

        AiSearchAnswerResponse response = noteSearchService.ask(request);

        assertThat(response.getAnswer()).contains("[100]");
        assertThat(response.getReferences()).hasSize(1);
        assertThat(response.getReferences().get(0).getNoteId()).isEqualTo(100L);
    }

    @Test
    void askShouldReturnCachedResponseWhenPresent() throws Exception {
        AiSearchAnswerResponse cached = AiSearchAnswerResponse.builder()
            .question("How is JWT used?")
            .answer("cached answer")
            .references(List.of())
            .build();
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(any())).thenReturn(objectMapper.writeValueAsString(cached));
        when(aiSearchCacheService.getSearchCacheVersion(1L)).thenReturn("0");
        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used?");

        AiSearchAnswerResponse response = noteSearchService.ask(request);

        assertThat(response.getAnswer()).isEqualTo("cached answer");
        verify(aiClient, org.mockito.Mockito.never()).expandSearchKeywords(any());
    }
}
