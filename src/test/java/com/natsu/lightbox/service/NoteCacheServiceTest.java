package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.vo.NoteSummaryResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class NoteCacheServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private Cursor<String> cursor;

    private ObjectMapper objectMapper;
    private NoteCacheService noteCacheService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        noteCacheService = new NoteCacheService(redisTemplate, objectMapper);
    }

    @Test
    void getOrLoadShouldReturnSerializedPageFromCache() throws Exception {
        String key = "lightbox:note:list:1:active:page=1:size=10:folder=all:tag=all:pinned=all";
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        PageResponse<NoteSummaryResponse> cached = PageResponse.<NoteSummaryResponse>builder()
            .pageNum(1)
            .pageSize(10)
            .total(1)
            .records(List.of(NoteSummaryResponse.builder()
                .id(100L)
                .title("Cached")
                .pinned(false)
                .tags(List.of(TagResponse.builder().id(11L).name("Java").build()))
                .updatedAt(LocalDateTime.of(2026, 7, 9, 10, 0))
                .build()))
            .build();
        when(valueOperations.get(key)).thenReturn(objectMapper.writeValueAsString(cached));
        AtomicBoolean loaded = new AtomicBoolean(false);

        PageResponse<NoteSummaryResponse> response = noteCacheService.getOrLoad(
            key,
            new TypeReference<>() {},
            () -> {
                loaded.set(true);
                return PageResponse.<NoteSummaryResponse>builder().records(List.of()).build();
            },
            Duration.ofMinutes(10));

        assertThat(response.getRecords()).extracting(NoteSummaryResponse::getTitle).containsExactly("Cached");
        assertThat(response.getRecords().get(0).getTags()).extracting(TagResponse::getName).containsExactly("Java");
        assertThat(loaded).isFalse();
        verify(valueOperations, never()).set(eq(key), any(), any(Duration.class));
    }

    @Test
    void getOrLoadShouldStoreLoadedValueOnMiss() {
        String key = NoteCacheService.noteDetailKey(1L, 100L);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(key)).thenReturn(null);

        TagResponse response = noteCacheService.getOrLoad(
            key,
            new TypeReference<>() {},
            () -> TagResponse.builder().id(11L).name("Java").build(),
            Duration.ofMinutes(10));

        assertThat(response.getName()).isEqualTo("Java");
        verify(valueOperations).set(eq(key), any(String.class), any(Duration.class));
    }

    @Test
    void getOrLoadShouldCacheNullAsShortLivedMarkerAndReuseIt() {
        String key = NoteCacheService.noteDetailKey(1L, 404L);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(key)).thenReturn(null);

        TagResponse first = noteCacheService.getOrLoad(
            key, new TypeReference<>() {}, () -> null, Duration.ofMinutes(10));

        assertThat(first).isNull();
        ArgumentCaptor<String> valueCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Duration> ttlCaptor = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(eq(key), valueCaptor.capture(), ttlCaptor.capture());
        // A null result must not be stored as the JSON literal "null" (the old bug)...
        assertThat(valueCaptor.getValue()).isNotEqualTo("null");
        // ...and must use a short TTL, well under the 10-minute value TTL requested.
        assertThat(ttlCaptor.getValue()).isLessThanOrEqualTo(Duration.ofSeconds(60));

        // A subsequent lookup that finds the marker must return null without hitting the loader.
        when(valueOperations.get(key)).thenReturn(valueCaptor.getValue());
        AtomicBoolean loaderCalled = new AtomicBoolean(false);
        TagResponse second = noteCacheService.getOrLoad(
            key,
            new TypeReference<>() {},
            () -> {
                loaderCalled.set(true);
                return TagResponse.builder().id(11L).name("Java").build();
            },
            Duration.ofMinutes(10));

        assertThat(second).isNull();
        assertThat(loaderCalled).isFalse();
    }

    @Test
    void evictByPrefixShouldScanAndDeleteMatches() {
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn("lightbox:note:list:1:a", "lightbox:note:list:1:b");

        noteCacheService.evictByPrefix(NoteCacheService.noteListPrefix(1L));

        verify(redisTemplate).scan(any(ScanOptions.class));
        verify(redisTemplate).delete(List.of("lightbox:note:list:1:a", "lightbox:note:list:1:b"));
    }

    @Test
    void getOrLoadWithCacheDisabledShouldBypassRedisAndSingleflight() {
        NoteCacheService disabled = new NoteCacheService(redisTemplate, objectMapper, null, false);

        TagResponse result = disabled.getOrLoad(
            "lightbox:note:detail:1",
            new TypeReference<TagResponse>() {},
            () -> TagResponse.builder().id(11L).name("direct").build(),
            Duration.ofMinutes(10));

        assertThat(result.getName()).isEqualTo("direct");
        // Neither a cache read nor a write may happen on the origin path.
        verify(redisTemplate, never()).opsForValue();
    }
}
