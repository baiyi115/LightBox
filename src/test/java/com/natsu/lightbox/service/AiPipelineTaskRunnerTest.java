package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiRateLimiter;
import com.natsu.lightbox.service.ai.AiPipelineTaskRunner;
import com.natsu.lightbox.vo.AiPipelineDeadLetterResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class AiPipelineTaskRunnerTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ListOperations<String, String> listOps;
    private AiRateLimiter aiRateLimiter;
    private AiPipelineTaskRunner runner;
    private ObjectMapper objectMapper;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        listOps = mock(ListOperations.class);
        aiRateLimiter = mock(AiRateLimiter.class);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.opsForList()).thenReturn(listOps);
        lenient().when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        lenient().when(aiRateLimiter.acquire(anyLong())).thenReturn(true);
        objectMapper = new ObjectMapper();

        AiProperties aiProperties = new AiProperties();
        aiProperties.getPipeline().setRetryBackoff(Duration.ofMillis(1));
        runner = new AiPipelineTaskRunner(redisTemplate, aiRateLimiter, aiProperties, objectMapper);
    }

    @Test
    void shouldSkipWhenAlreadyProcessed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(true);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
    }

    @Test
    void shouldRunOnceAndMarkProcessed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(1);
        verify(valueOps).set(anyString(), org.mockito.ArgumentMatchers.eq("1"),
            org.mockito.ArgumentMatchers.any(java.time.Duration.class));
        verify(redisTemplate).execute(any(), anyList(), anyString());
    }

    @Test
    void shouldSkipWhenAnotherWorkerOwnsLock() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
        verify(aiRateLimiter, never()).acquire(anyLong());
        verify(listOps, never()).leftPush(anyString(), anyString());
    }

    @Test
    void shouldRecheckDoneMarkerAfterLocking() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false, true);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
        verify(aiRateLimiter, never()).acquire(anyLong());
        verify(redisTemplate).execute(any(), anyList(), anyString());
    }

    @Test
    void shouldRetryThenSucceed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", () -> {
            if (attempts.incrementAndGet() < 2) {
                throw new RuntimeException("boom");
            }
        });

        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void shouldDeadLetterAfterMaxAttempts() throws Exception {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", () -> {
            attempts.incrementAndGet();
            throw new RuntimeException("always fails");
        });

        assertThat(attempts.get()).isEqualTo(3);
        ArgumentCaptor<String> entryCaptor = ArgumentCaptor.forClass(String.class);
        verify(listOps).leftPush(anyString(), entryCaptor.capture());
        verify(listOps).trim(anyString(), anyLong(), anyLong());
        AiPipelineDeadLetterResponse entry = objectMapper.readValue(
            entryCaptor.getValue(), AiPipelineDeadLetterResponse.class);
        assertThat(entry.getTask()).isEqualTo("summary");
        assertThat(entry.getNoteId()).isEqualTo(1L);
        assertThat(entry.getUserId()).isEqualTo(7L);
        assertThat(entry.getFingerprint()).isEqualTo("fp");
        assertThat(entry.getReason()).isEqualTo("always fails");
    }

    @Test
    void shouldNotRunWorkWhenRateLimitTokenUnavailable() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(aiRateLimiter.acquire(anyLong())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, 7L, "fp", attempts::incrementAndGet);

        assertThat(attempts.get()).isEqualTo(0);
        verify(listOps).leftPush(anyString(), anyString());
        verify(listOps).trim(anyString(), anyLong(), anyLong());
    }

    @Test
    void shouldSkipWorkWhenNoteIdNull() {
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", null, 7L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
    }

    @Test
    void shouldReadRecentDeadLettersAndSkipMalformedEntries() throws Exception {
        AiPipelineDeadLetterResponse entry = AiPipelineDeadLetterResponse.builder()
            .task("embedding")
            .noteId(10L)
            .userId(7L)
            .fingerprint("fp")
            .timestamp(123L)
            .reason("failed")
            .build();
        AiPipelineDeadLetterResponse anotherUserEntry = AiPipelineDeadLetterResponse.builder()
            .task("summary")
            .noteId(20L)
            .userId(8L)
            .fingerprint("other")
            .timestamp(124L)
            .reason("other failure")
            .build();
        when(listOps.range(anyString(), anyLong(), anyLong())).thenReturn(List.of(
            objectMapper.writeValueAsString(anotherUserEntry),
            objectMapper.writeValueAsString(entry),
            "not-json"));

        List<AiPipelineDeadLetterResponse> result = runner.recentDeadLetters(7L, 2);

        assertThat(result).singleElement().satisfies(item -> {
            assertThat(item.getTask()).isEqualTo("embedding");
            assertThat(item.getNoteId()).isEqualTo(10L);
            assertThat(item.getReason()).isEqualTo("failed");
        });
    }
}
