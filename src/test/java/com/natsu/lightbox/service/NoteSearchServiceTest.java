package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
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
import com.natsu.lightbox.service.search.NoteAiAnswerService;
import com.natsu.lightbox.service.search.NoteDocument;
import com.natsu.lightbox.service.search.NoteKeywordSearcher;
import com.natsu.lightbox.service.search.NoteSearchDocuments;
import com.natsu.lightbox.service.search.NoteSearchIndexOperations;
import com.natsu.lightbox.service.search.NoteSearchQuerySupport;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.vo.AiSearchAnswerResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class NoteSearchServiceTest {

    @Mock
    private ElasticsearchOperations elasticsearchOperations;
    @Mock
    private AiClient aiClient;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private IndexOperations indexOperations;
    @Mock
    private NoteMapper noteMapper;
    @Mock
    private DemoAccessPolicy demoAccessPolicy;

    private NoteSearchService noteSearchService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AiProperties aiProperties = new AiProperties();

    @BeforeEach
    void setUp() {
        Executor directExecutor = Runnable::run;
        aiProperties.setAnswerCacheTtl(Duration.ofMinutes(5));
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(elasticsearchOperations.indexOps(NoteDocument.class)).thenReturn(indexOperations);
        lenient().when(indexOperations.exists()).thenReturn(true);
        NoteSearchIndexOperations searchIndexOperations = new NoteSearchIndexOperations(
            elasticsearchOperations, stringRedisTemplate);
        NoteSearchQuerySupport querySupport = new NoteSearchQuerySupport();
        NoteKeywordSearcher keywordSearcher = new NoteKeywordSearcher(
            elasticsearchOperations, noteMapper, demoAccessPolicy, searchIndexOperations, querySupport);
        NoteAiAnswerService aiAnswerService = new NoteAiAnswerService(
            elasticsearchOperations, aiClient, directExecutor, stringRedisTemplate, objectMapper,
            aiProperties, noteMapper, demoAccessPolicy, searchIndexOperations, querySupport);
        noteSearchService = new NoteSearchService(searchIndexOperations, keywordSearcher, aiAnswerService);

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void isolatedWorkspaceSearchShouldUseDatabaseWithoutCheckingElasticsearch() {
        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(true);
        NoteEntity note = new NoteEntity();
        note.setId(10L);
        note.setTitle("Demo note");
        note.setContentPlain("Deployment checklist");
        when(noteMapper.searchByLike(1L, "deployment", 20, 0)).thenReturn(List.of(note));
        when(noteMapper.countByLike(1L, "deployment")).thenReturn(1L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("deployment");
        request.setPageNum(1);
        request.setPageSize(20);

        var response = noteSearchService.search(request);

        assertThat(response.getRecords()).hasSize(1);
        verify(elasticsearchOperations, never()).search(any(Query.class), eq(NoteDocument.class));
    }

    @Test
    void askShouldBuildAnswerWithReferences() {
        when(valueOperations.get("lightbox:ai-search:version:1")).thenReturn("0");
        when(aiClient.expandSearchKeywords("How is JWT used in this project?"))
            .thenReturn(List.of("JWT", "Spring Security"));
        when(aiClient.extractSearchTopics("How is JWT used in this project?"))
            .thenReturn(List.of());
        when(aiClient.answerQuestion(eq("How is JWT used in this project?"), any()))
            .thenReturn("JWT authentication is handled by Spring Security filters [1][2].");

        SearchHits<NoteDocument> directHits = hits(
            hit(document(100L, "Security Design", "JWT filter and token provider implementation."),
                "JWT filter and token provider implementation."),
            hit(document(101L, "Login Flow", "Spring Security login and token issue."),
                "Spring Security login and token issue.")
        );
        SearchHits<NoteDocument> expandedHits = hits(
            hit(document(101L, "Login Flow", "Spring Security login and token issue."),
                "Spring Security login and token issue."),
            hit(document(102L, "API Gateway", "JWT parsing in gateway."),
                "JWT parsing in gateway.")
        );

        when(elasticsearchOperations.search(any(Query.class), eq(NoteDocument.class)))
            .thenReturn(directHits, expandedHits, expandedHits);

        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used in this project?");

        AiSearchAnswerResponse response = noteSearchService.ask(request);

        assertThat(response.getAnswer()).contains("[1][2]");
        assertThat(response.getReferences()).hasSize(3);
        assertThat(response.getReferences().get(0).getNoteId()).isEqualTo(100L);
        assertThat(response.getReferences().get(1).getNoteId()).isEqualTo(101L);
        assertThat(response.getReferences().get(2).getNoteId()).isEqualTo(102L);

        ArgumentCaptor<List<AiSearchReference>> referencesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).answerQuestion(eq("How is JWT used in this project?"), referencesCaptor.capture());
        verify(aiClient).extractSearchTopics("How is JWT used in this project?");
        assertThat(referencesCaptor.getValue()).extracting(AiSearchReference::noteId)
            .containsExactly(100L, 101L, 102L);
    }

    @Test
    void askShouldReturnCachedResponseWhenPresent() throws Exception {
        AiSearchAnswerResponse cached = AiSearchAnswerResponse.builder()
            .question("How is JWT used in this project?")
            .answer("cached answer")
            .references(List.of())
            .build();
        when(valueOperations.get(any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            if (key.startsWith("lightbox:ai-search:version:")) {
                return "0";
            }
            return objectMapper.writeValueAsString(cached);
        });

        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used in this project?");

        AiSearchAnswerResponse response = noteSearchService.ask(request);

        assertThat(response.getAnswer()).isEqualTo("cached answer");
        verify(aiClient, never()).expandSearchKeywords(any());
        verify(indexOperations, never()).exists();
        verify(elasticsearchOperations, never()).search(any(Query.class), eq(NoteDocument.class));
    }

    @Test
    void askShouldReturnCachedResponseWithoutCheckingSearchAvailability() throws Exception {
        AiSearchAnswerResponse cached = AiSearchAnswerResponse.builder()
            .question("How is JWT used in this project?")
            .answer("cached answer")
            .references(List.of())
            .build();
        when(valueOperations.get(any())).thenAnswer(invocation -> {
            String key = invocation.getArgument(0);
            if (key.startsWith("lightbox:ai-search:version:")) {
                return "0";
            }
            return objectMapper.writeValueAsString(cached);
        });

        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used in this project?");

        noteSearchService.ask(request);
        noteSearchService.ask(request);

        verify(indexOperations, never()).exists();
        verify(elasticsearchOperations, never()).search(any(Query.class), eq(NoteDocument.class));
    }

    @Test
    void askShouldFallbackToDatabaseRecallWhenElasticsearchUnavailable() {
        String question = "How is JWT used in this project?";
        when(valueOperations.get("lightbox:ai-search:version:1")).thenReturn("0");
        when(indexOperations.exists()).thenThrow(new RuntimeException("Connection refused"));
        when(noteMapper.searchByLike(1L, question, 5, 0))
            .thenReturn(List.of(noteEntity(100L, "JWT", "JWT token flow")));
        when(aiClient.expandSearchKeywords(question)).thenReturn(List.of());
        when(aiClient.extractSearchTopics(question)).thenReturn(List.of());
        when(aiClient.answerQuestion(eq(question), any())).thenReturn("fallback answer [1]");

        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion(question);

        AiSearchAnswerResponse response = noteSearchService.ask(request);

        assertThat(response.getAnswer()).isEqualTo("fallback answer [1]");
        assertThat(response.getReferences()).extracting("noteId").containsExactly(100L);
        verify(noteMapper).searchByLike(1L, question, 5, 0);
    }

    @Test
    void searchShouldUseFallbackWhenElasticsearchUnavailable() {
        when(indexOperations.exists()).thenThrow(new RuntimeException("Connection refused"));
        when(noteMapper.searchByLike(1L, "jwt", 10, 0)).thenReturn(List.of(noteEntity(100L, "JWT", "JWT token flow")));
        when(noteMapper.countByLike(1L, "jwt")).thenReturn(12L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(1);
        request.setPageSize(10);

        var response = noteSearchService.search(request);

        assertThat(response.getTotal()).isEqualTo(12L);
        assertThat(response.getRecords()).hasSize(1);
        assertThat(response.getRecords().get(0).getNoteId()).isEqualTo(100L);
        verify(noteMapper).searchByLike(1L, "jwt", 10, 0);
        verify(noteMapper).countByLike(1L, "jwt");
    }

    @Test
    void searchNotesShouldUseDatabaseFallbackWhenElasticsearchUnavailable() {
        when(indexOperations.exists()).thenThrow(new RuntimeException("Connection refused"));
        when(noteMapper.searchByLike(1L, "roadmap", 5, 0))
            .thenReturn(List.of(noteEntity(100L, "Roadmap", "Deployment plan")));

        List<AiSearchReference> references = noteSearchService.searchNotes("roadmap", 1L);

        assertThat(references).extracting(AiSearchReference::noteId).containsExactly(100L);
        verify(noteMapper).searchByLike(1L, "roadmap", 5, 0);
    }

    @Test
    void searchFallbackShouldApplyPageOffset() {
        when(indexOperations.exists()).thenThrow(new RuntimeException("Connection refused"));
        when(noteMapper.searchByLike(1L, "jwt", 10, 20)).thenReturn(List.of());
        when(noteMapper.countByLike(1L, "jwt")).thenReturn(25L);
        NoteSearchRequest request = new NoteSearchRequest();
        request.setKeyword("jwt");
        request.setPageNum(3);
        request.setPageSize(10);

        var response = noteSearchService.search(request);

        assertThat(response.getPageNum()).isEqualTo(3);
        assertThat(response.getPageSize()).isEqualTo(10);
        assertThat(response.getTotal()).isEqualTo(25L);
        verify(noteMapper).searchByLike(1L, "jwt", 10, 20);
    }

    @Test
    void syncShouldInvalidateAiCachesWhenElasticsearchIsUnavailable() {
        NoteDocument document = document(100L, "Updated", "new content");
        when(elasticsearchOperations.save(document)).thenThrow(new RuntimeException("Connection refused"));

        noteSearchService.sync(document);

        verify(valueOperations).increment("lightbox:ai-search:version:1");
    }

    @Test
    void deleteShouldInvalidateAiCachesWhenElasticsearchIsUnavailable() {
        when(elasticsearchOperations.delete(NoteSearchDocuments.documentId(100L, 1L), NoteDocument.class))
            .thenThrow(new RuntimeException("Connection refused"));

        noteSearchService.delete(100L, 1L);

        verify(valueOperations).increment("lightbox:ai-search:version:1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getNoteContentByIdShouldFilterByUser() {
        SearchHit<NoteDocument> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(document(100L, "Owned", "private content"));
        SearchHits<NoteDocument> hits = mock(SearchHits.class);
        when(hits.iterator()).thenReturn(List.of(hit).iterator());
        when(elasticsearchOperations.search(any(Query.class), eq(NoteDocument.class), any()))
            .thenReturn(hits);

        var content = noteSearchService.getNoteContentById(100L, 1L);

        assertThat(content).contains("private content");
        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(elasticsearchOperations).search(queryCaptor.capture(), eq(NoteDocument.class), any());
        NativeQuery query = (NativeQuery) queryCaptor.getValue();
        assertThat(query.getQuery().toString()).contains("noteId", "100", "userId", "1");
    }

    @Test
    void askShouldDeduplicateConcurrentRequestsForSameQuestion() throws Exception {
        when(valueOperations.get("lightbox:ai-search:version:1")).thenReturn("0");
        when(aiClient.expandSearchKeywords("How is JWT used in this project?"))
            .thenReturn(List.of("JWT"));
        when(aiClient.extractSearchTopics("How is JWT used in this project?"))
            .thenReturn(List.of("Security"));

        SearchHits<NoteDocument> directHits = hits(
            hit(document(100L, "Security Design", "JWT filter and token provider implementation."),
                "JWT filter and token provider implementation."));
        SearchHits<NoteDocument> expandedHits = hits(
            hit(document(101L, "Gateway", "JWT parsing in gateway."),
                "JWT parsing in gateway."));
        when(elasticsearchOperations.search(any(Query.class), eq(NoteDocument.class)))
            .thenReturn(directHits, expandedHits, expandedHits);

        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger answerCalls = new AtomicInteger();
        when(aiClient.answerQuestion(eq("How is JWT used in this project?"), any()))
            .thenAnswer(invocation -> {
                answerCalls.incrementAndGet();
                started.countDown();
                release.await(2, TimeUnit.SECONDS);
                return "JWT authentication is handled by Spring Security filters [1][2].";
            });

        AiSearchRequest request = new AiSearchRequest();
        request.setQuestion("How is JWT used in this project?");

        var pool = Executors.newFixedThreadPool(2);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        try {
            Future<AiSearchAnswerResponse> first = pool.submit(() -> {
                SecurityContextHolder.getContext().setAuthentication(authentication);
                return noteSearchService.ask(request);
            });
            // The first caller registers its in-flight future before blocking here, so once
            // it is inside answerQuestion the entry is guaranteed to be published.
            started.await(2, TimeUnit.SECONDS);

            AtomicReference<Thread> secondThread = new AtomicReference<>();
            Future<AiSearchAnswerResponse> second = pool.submit(() -> {
                secondThread.set(Thread.currentThread());
                SecurityContextHolder.getContext().setAuthentication(authentication);
                return noteSearchService.ask(request);
            });

            // Releasing the first caller before the second one has joined would let the
            // in-flight entry be removed first, so the second caller would legitimately
            // start its own request and the assertion below would fail spuriously.
            awaitJoinedInFlightRequest(secondThread);
            release.countDown();

            AiSearchAnswerResponse firstResponse = first.get(2, TimeUnit.SECONDS);
            AiSearchAnswerResponse secondResponse = second.get(2, TimeUnit.SECONDS);

            assertThat(firstResponse.getAnswer()).isEqualTo(secondResponse.getAnswer());
            assertThat(answerCalls.get()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Blocks until the second caller has parked inside {@code CompletableFuture.join()}, i.e.
     * it has found the in-flight request and is waiting on it. {@code join()} parks the thread,
     * so {@link Thread.State#WAITING} is the signal; the only other blocking point it could
     * reach is the latch in the mocked AI client, which parks as {@code TIMED_WAITING}. That
     * case means deduplication did not happen, so this method simply gives up on the deadline
     * and lets the assertion report the real failure instead of hanging.
     */
    private void awaitJoinedInFlightRequest(AtomicReference<Thread> secondThread) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        Thread thread;
        while ((thread = secondThread.get()) == null && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        while (thread != null && thread.getState() != Thread.State.WAITING
            && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    @SuppressWarnings("unchecked")
    private SearchHits<NoteDocument> hits(SearchHit<NoteDocument>... hits) {
        SearchHits<NoteDocument> searchHits = mock(SearchHits.class);
        when(searchHits.getSearchHits()).thenReturn(List.of(hits));
        return searchHits;
    }

    @SuppressWarnings("unchecked")
    private SearchHit<NoteDocument> hit(NoteDocument document, String highlight) {
        SearchHit<NoteDocument> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(document);
        when(hit.getHighlightField("content_plain")).thenReturn(List.of(highlight));
        return hit;
    }

    private NoteDocument document(Long noteId, String title, String contentPlain) {
        return NoteDocument.builder()
            .id("1_" + noteId)
            .noteId(noteId)
            .userId(1L)
            .title(title)
            .contentPlain(contentPlain)
            .updatedAt(LocalDateTime.now())
            .build();
    }

    private NoteEntity noteEntity(Long noteId, String title, String contentPlain) {
        NoteEntity entity = new NoteEntity();
        entity.setId(noteId);
        entity.setTitle(title);
        entity.setContentPlain(contentPlain);
        return entity;
    }
}
