package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.natsu.lightbox.common.AfterCommitExecutor;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.dto.NoteQueryRequest;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class NoteCacheServiceTest {

    private static final TypeReference<PageResponse<NoteSummaryResponse>> PAGE = new TypeReference<>() {};

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private Cursor<String> cursor;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
    private final NoteQueryRequest request = new NoteQueryRequest();
    private NoteCacheService cache;

    @BeforeEach
    void setUp() {
        cache = new NoteCacheService(
                redisTemplate, objectMapper, new AfterCommitExecutor(), new LightboxMetrics(null), true);
    }

    @Test
    void hitIsServedUnderTheCurrentListVersion() throws Exception {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("lightbox:note:list-version:1")).thenReturn("4");
        String key = NoteCacheService.noteListKey(1L, "4", "active", request);
        when(valueOperations.get(key)).thenReturn(objectMapper.writeValueAsString(page("Cached")));

        var response = cache.getOrLoadNoteList(1L, "active", request, PAGE, () -> page("Loaded"));

        assertThat(response.getRecords())
                .extracting(NoteSummaryResponse::getTitle)
                .containsExactly("Cached");
        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test
    void missLoadsOnceAndStoresUnderTheVersionedKey() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        AtomicInteger loads = new AtomicInteger();

        var response = cache.getOrLoadNoteList(1L, "trash", request, PAGE, () -> {
            loads.incrementAndGet();
            return page("Loaded");
        });

        assertThat(response.getRecords())
                .extracting(NoteSummaryResponse::getTitle)
                .containsExactly("Loaded");
        assertThat(loads).hasValue(1);
        verify(valueOperations)
                .set(eq(NoteCacheService.noteListKey(1L, "0", "trash", request)), anyString(), any(Duration.class));
    }

    @Test
    void evictionBumpsTheVersionInsteadOfScanningTheKeyspace() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        cache.evictNoteLists(1L);

        verify(valueOperations).increment("lightbox:note:list-version:1");
        verify(redisTemplate, never()).scan(any(ScanOptions.class));
    }

    @Test
    void redisOutageFallsBackToTheLoader() {
        when(redisTemplate.opsForValue()).thenThrow(new IllegalStateException("redis down"));

        var response = cache.getOrLoadNoteList(1L, "active", request, PAGE, () -> page("Loaded"));

        assertThat(response.getRecords())
                .extracting(NoteSummaryResponse::getTitle)
                .containsExactly("Loaded");
    }

    @Test
    void disabledCacheBypassesRedisEntirely() {
        var disabled = new NoteCacheService(
                redisTemplate, objectMapper, new AfterCommitExecutor(), new LightboxMetrics(null), false);

        var response = disabled.getOrLoadNoteList(1L, "active", request, PAGE, () -> page("Direct"));

        assertThat(response.getRecords())
                .extracting(NoteSummaryResponse::getTitle)
                .containsExactly("Direct");
        verify(redisTemplate, never()).opsForValue();
    }

    @Test
    void evictByPrefixShouldScanAndDeleteMatches() {
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn("agent:action:1:a", "agent:action:1:b");

        cache.evictByPrefix("agent:action:1:");

        verify(redisTemplate).delete(List.of("agent:action:1:a", "agent:action:1:b"));
    }

    @Test
    void treeIsServedFromTheWorkspaceVersionWithoutTouchingTheLoader() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("lightbox:note:list-version:1")).thenReturn("7");
        when(valueOperations.get("lightbox:note:tree-json:1:v7"))
                .thenReturn("{\"code\":0,\"data\":{\"nodes\":[{\"id\":1,\"title\":\"Cached page\"}],\"tags\":[]}}");

        String body = cache.getOrLoadNoteTreeJson(1L, () -> {
            throw new AssertionError("cache hit must not run the loader");
        });

        assertThat(body).contains("\"title\":\"Cached page\"");
    }

    @Test
    void treeMissLoadsOnceAndStoresTheBodyUnderTheVersionedKey() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        AtomicInteger loads = new AtomicInteger();

        String body = cache.getOrLoadNoteTreeJson(1L, () -> {
            loads.incrementAndGet();
            return "{\"code\":0,\"data\":{\"nodes\":[],\"tags\":[]}}";
        });

        assertThat(body).isEqualTo("{\"code\":0,\"data\":{\"nodes\":[],\"tags\":[]}}");
        assertThat(loads).hasValue(1);
        // Stored as the text it is: re-encoding it would add a second JSON layer
        // and cost the write the conversion the change exists to remove.
        verify(valueOperations)
                .set(
                        eq("lightbox:note:tree-json:1:v0"),
                        eq("{\"code\":0,\"data\":{\"nodes\":[],\"tags\":[]}}"),
                        any(Duration.class));
    }

    private static PageResponse<NoteSummaryResponse> page(String title) {
        return PageResponse.<NoteSummaryResponse>builder()
                .pageNum(1)
                .pageSize(20)
                .total(1)
                .records(List.of(NoteSummaryResponse.builder()
                        .id(100L)
                        .title(title)
                        .pinned(false)
                        .updatedAt(LocalDateTime.of(2026, 7, 9, 10, 0))
                        .build()))
                .build();
    }
}
