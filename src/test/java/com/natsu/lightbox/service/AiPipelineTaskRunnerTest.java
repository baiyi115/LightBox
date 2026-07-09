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

import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiRateLimiter;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class AiPipelineTaskRunnerTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private ListOperations<String, String> listOps;
    private AiRateLimiter aiRateLimiter;
    private AiPipelineTaskRunner runner;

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

        AiProperties aiProperties = new AiProperties();
        aiProperties.getPipeline().setRetryBackoff(Duration.ofMillis(1));
        runner = new AiPipelineTaskRunner(redisTemplate, aiRateLimiter, aiProperties);
    }

    @Test
    void shouldSkipWhenAlreadyProcessed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(true);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
    }

    @Test
    void shouldRunOnceAndMarkProcessed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, "fp", counter::incrementAndGet);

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

        runner.run("summary", 1L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
        verify(aiRateLimiter, never()).acquire(anyLong());
        verify(listOps, never()).leftPush(anyString(), anyString());
    }

    @Test
    void shouldRecheckDoneMarkerAfterLocking() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false, true);
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", 1L, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
        verify(aiRateLimiter, never()).acquire(anyLong());
        verify(redisTemplate).execute(any(), anyList(), anyString());
    }

    @Test
    void shouldRetryThenSucceed() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, "fp", () -> {
            if (attempts.incrementAndGet() < 2) {
                throw new RuntimeException("boom");
            }
        });

        assertThat(attempts.get()).isEqualTo(2);
    }

    @Test
    void shouldDeadLetterAfterMaxAttempts() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, "fp", () -> {
            attempts.incrementAndGet();
            throw new RuntimeException("always fails");
        });

        assertThat(attempts.get()).isEqualTo(3);
        verify(listOps).leftPush(anyString(), anyString());
        verify(listOps).trim(anyString(), anyLong(), anyLong());
    }

    @Test
    void shouldNotRunWorkWhenRateLimitTokenUnavailable() {
        when(redisTemplate.hasKey(anyString())).thenReturn(false);
        when(aiRateLimiter.acquire(anyLong())).thenReturn(false);
        AtomicInteger attempts = new AtomicInteger();

        runner.run("summary", 1L, "fp", attempts::incrementAndGet);

        assertThat(attempts.get()).isEqualTo(0);
        verify(listOps).leftPush(anyString(), anyString());
        verify(listOps).trim(anyString(), anyLong(), anyLong());
    }

    @Test
    void shouldSkipWorkWhenNoteIdNull() {
        AtomicInteger counter = new AtomicInteger();

        runner.run("summary", null, "fp", counter::incrementAndGet);

        assertThat(counter.get()).isEqualTo(0);
    }
}
