package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@ExtendWith(MockitoExtension.class)
class DemoPreviewCodeServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private DemoSessionService demoSessionService;

    private DemoPreviewCodeService previewCodeService;

    @BeforeEach
    void setUp() {
        previewCodeService = new DemoPreviewCodeService(redisTemplate, demoSessionService);
    }

    @Test
    void createShouldStoreShortLivedOneTimeCode() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        var response = previewCodeService.create(7L);

        assertThat(response.code()).isNotBlank();
        verify(valueOperations).set(startsWith("lightbox:demo:preview:"), eq("7"), any(Duration.class));
    }

    @Test
    void exchangeShouldAtomicallyConsumeCodeAndCreatePreviewSession() {
        DemoSessionResponse session = new DemoSessionResponse(
                "session", "token", "Bearer", LocalDateTime.now().plusMinutes(30), null, 5, Map.of());
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("lightbox:demo:preview:code"))))
                .thenReturn("7");
        when(demoSessionService.createPreviewSession(7L, "127.0.0.1")).thenReturn(session);

        assertThat(previewCodeService.exchange("code", "127.0.0.1")).isSameAs(session);
    }

    @Test
    void exchangeShouldRejectExpiredOrReusedCode() {
        when(redisTemplate.execute(any(RedisScript.class), anyList())).thenReturn(null);

        assertThatThrownBy(() -> previewCodeService.exchange("expired", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Preview code is invalid or expired");
    }
}
