package com.natsu.lightbox.service.search;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.AiSearchRequest;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.*;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class NoteAiAnswerBoundaryTest {
    @SuppressWarnings("unchecked")
    private NoteAiAnswerService service(Executor executor) {
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        var properties = new AiProperties();
        properties.setReadTimeout(Duration.ofMillis(1));
        properties.setTaskTimeout(Duration.ofMillis(1));
        return new NoteAiAnswerService(
                mock(AiClient.class),
                Runnable::run,
                redis,
                new ObjectMapper(),
                properties,
                mock(NoteMapper.class),
                mock(DemoAccessPolicy.class),
                mock(AiSearchCacheService.class),
                null,
                executor);
    }

    private AiSearchRequest request() {
        var request = new AiSearchRequest();
        request.setQuestion("same question");
        return request;
    }

    @Test
    void rejectedSubmissionMustRemoveFutureSoSameQuestionCanRetry() {
        var submitted = new AtomicInteger();
        var service =
                service(
                        command -> {
                            submitted.incrementAndGet();
                            throw new RejectedExecutionException("full");
                        });
        try (var identity = mockStatic(SecurityUtils.class)) {
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> service.ask(request()))
                        .isInstanceOf(BusinessException.class)
                        .hasMessageContaining("繁忙");
                assertThat((Map<?, ?>) ReflectionTestUtils.getField(service, "inFlightAskRequests"))
                        .isEmpty();
            }
        }
        assertThat(submitted).hasValue(2);
    }

    @Test
    void queuedButNeverStartedWorkMustTimeOutAndReleaseDeduplicationEntry() {
        var service = service(command -> {});
        try (var identity = mockStatic(SecurityUtils.class)) {
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
            assertThatThrownBy(() -> service.ask(request())).isInstanceOf(BusinessException.class);
            assertThat((Map<?, ?>) ReflectionTestUtils.getField(service, "inFlightAskRequests"))
                    .isEmpty();
        }
    }
}
