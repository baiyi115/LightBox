package com.natsu.lightbox.service.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import com.natsu.lightbox.service.search.vector.VectorSearchResult;
import com.natsu.lightbox.service.search.vector.VectorSearchService;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

class NoteAiAnswerServiceHybridTest {

    private AiClient aiClient;
    private NoteMapper noteMapper;
    private DemoAccessPolicy demoAccessPolicy;
    private AiSearchCacheService aiSearchCacheService;
    private VectorSearchService vectorSearchService;
    private NoteAiAnswerService noteAiAnswerService;

    @BeforeEach
    void setUp() {
        aiClient = mock(AiClient.class);
        noteMapper = mock(NoteMapper.class);
        demoAccessPolicy = mock(DemoAccessPolicy.class);
        aiSearchCacheService = mock(AiSearchCacheService.class);
        vectorSearchService = mock(VectorSearchService.class);
        StringRedisTemplate stringRedisTemplate = mock(StringRedisTemplate.class);
        ObjectMapper objectMapper = new ObjectMapper();
        AiProperties aiProperties = new AiProperties();
        Executor directExecutor = Runnable::run;

        when(demoAccessPolicy.isIsolatedWorkspace()).thenReturn(false);

        noteAiAnswerService = new NoteAiAnswerService(
            aiClient,
            directExecutor,
            stringRedisTemplate,
            objectMapper,
            aiProperties,
            noteMapper,
            demoAccessPolicy,
            aiSearchCacheService,
            vectorSearchService
        );
    }

    @Test
    void searchNotesShouldFuseLexicalAndVectorUsingRrf() {
        NoteEntity lexicalNote = new NoteEntity();
        lexicalNote.setId(101L);
        lexicalNote.setTitle("Lexical Title");
        lexicalNote.setContentPlain("Matches keyword directly");
        when(noteMapper.searchByFulltext(eq(1L), eq("database"), anyInt(), eq(0)))
            .thenReturn(List.of(lexicalNote));

        when(vectorSearchService.isAvailable()).thenReturn(true);
        VectorSearchResult vectorResult = VectorSearchResult.builder()
            .noteId(202L)
            .title("Vector Title")
            .text("Matches semantic concept of persistence engine")
            .score(0.88)
            .build();
        NoteEntity vectorNote = new NoteEntity();
        vectorNote.setId(202L); vectorNote.setUserId(1L); vectorNote.setTitle("Vector Title");
        when(noteMapper.selectById(202L)).thenReturn(vectorNote);
        when(vectorSearchService.search(eq(1L), eq("database"), anyInt(), anyDouble()))
            .thenReturn(List.of(vectorResult));

        List<AiSearchReference> references = noteAiAnswerService.searchNotes("database", 1L);

        assertThat(references).hasSize(2);
        List<Long> noteIds = references.stream().map(AiSearchReference::noteId).toList();
        assertThat(noteIds).containsExactlyInAnyOrder(101L, 202L);
    }

    @Test
    void searchNotesShouldGracefullyFallbackToLexicalWhenVectorFails() {
        NoteEntity lexicalNote = new NoteEntity();
        lexicalNote.setId(101L);
        lexicalNote.setTitle("Lexical Title");
        lexicalNote.setContentPlain("Matches keyword directly");
        when(noteMapper.searchByFulltext(eq(1L), eq("database"), anyInt(), eq(0)))
            .thenReturn(List.of(lexicalNote));

        when(vectorSearchService.isAvailable()).thenReturn(true);
        when(vectorSearchService.search(anyLong(), anyString(), anyInt(), anyDouble()))
            .thenThrow(new RuntimeException("Redis connection refused"));

        List<AiSearchReference> references = noteAiAnswerService.searchNotes("database", 1L);

        assertThat(references).hasSize(1);
        assertThat(references.get(0).noteId()).isEqualTo(101L);
    }
}
