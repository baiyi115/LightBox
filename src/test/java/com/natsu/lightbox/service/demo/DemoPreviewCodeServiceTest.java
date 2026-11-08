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
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoPreviewSessionResponse;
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

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @Mock
    private DemoWorkspacePoolService poolService;

    private DemoPreviewCodeService previewCodeService;

    @BeforeEach
    void setUp() {
        previewCodeService =
                new DemoPreviewCodeService(redisTemplate, demoSessionService, demoSessionMapper, poolService);
    }

    @Test
    void createShouldStoreShortLivedOneTimeCode() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        var response = previewCodeService.create(7L);

        assertThat(response.code()).isNotBlank();
        verify(valueOperations).set(startsWith("lightbox:demo:preview:"), eq("7"), any(Duration.class));
    }

    @Test
    void exchangeShouldQueuePreparationAndRememberTheAdmin() {
        DemoPreviewSessionResponse preparing =
                DemoPreviewSessionResponse.preparing("session-1", LocalDateTime.now().plusMinutes(30));
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("lightbox:demo:preview:code"))))
                .thenReturn("7");
        when(poolService.schedulePreview("127.0.0.1")).thenReturn(preparing);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        assertThat(previewCodeService.exchange("code", "127.0.0.1")).isSameAs(preparing);

        verify(valueOperations)
                .set(eq("lightbox:demo:preview:session:session-1"), eq("7"), any(Duration.class));
    }

    @Test
    void exchangeShouldRejectExpiredOrReusedCode() {
        when(redisTemplate.execute(any(RedisScript.class), anyList())).thenReturn(null);

        assertThatThrownBy(() -> previewCodeService.exchange("expired", "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Preview code is invalid or expired");
    }

    @Test
    void statusShouldAnswerPreparingUntilTheWorkspaceIsActive() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("lightbox:demo:preview:session:session-1")).thenReturn("7");
        when(demoSessionMapper.selectById("session-1")).thenReturn(session("PREPARING"));

        DemoPreviewSessionResponse response = previewCodeService.status("session-1");

        assertThat(response.status()).isEqualTo(DemoPreviewSessionResponse.PREPARING);
        assertThat(response.accessToken()).isNull();
    }

    @Test
    void statusShouldIssueTheTokenOnceTheWorkspaceIsActive() {
        DemoSessionEntity session = session("ACTIVE");
        DemoSessionResponse issued = new DemoSessionResponse(
                "session-1", "token", "Bearer", LocalDateTime.now().plusMinutes(20), 42L, 5, Map.of("NOTE_EDIT", true));
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("lightbox:demo:preview:session:session-1")).thenReturn("7");
        when(demoSessionMapper.selectById("session-1")).thenReturn(session);
        when(demoSessionService.issuePreviewToken(session, 7L)).thenReturn(issued);

        DemoPreviewSessionResponse response = previewCodeService.status("session-1");

        assertThat(response.status()).isEqualTo(DemoPreviewSessionResponse.ACTIVE);
        assertThat(response.accessToken()).isEqualTo("token");
        assertThat(response.defaultNoteId()).isEqualTo(42L);
    }

    @Test
    void statusShouldRejectSessionsThisServerDidNotPrepare() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("lightbox:demo:preview:session:forged")).thenReturn(null);

        assertThatThrownBy(() -> previewCodeService.status("forged"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Preview session is invalid or expired");
    }

    private DemoSessionEntity session(String status) {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("session-1");
        session.setType("PREVIEW");
        session.setStatus(status);
        session.setExpiresAt(LocalDateTime.now().plusMinutes(20));
        return session;
    }
}
