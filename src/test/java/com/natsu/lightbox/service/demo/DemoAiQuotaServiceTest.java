package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.LoginUser;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class DemoAiQuotaServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private DemoAccessPolicy accessPolicy;

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void normalUserShouldNotConsumeDemoQuota() {
        authenticate("NORMAL", AuthTokenType.USER, null);

        new DemoAiQuotaService(redisTemplate, accessPolicy, demoConfigMapper).consume();

        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void demoSessionShouldConsumeSessionAndDailyQuotaAtomically() {
        authenticate("DEMO_SESSION", AuthTokenType.DEMO, "session-1");
        when(accessPolicy.requireActiveSession()).thenReturn(session());
        when(demoConfigMapper.selectById(1L)).thenReturn(config());
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);

        new DemoAiQuotaService(redisTemplate, accessPolicy, demoConfigMapper).consume();

        verify(redisTemplate).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void demoSessionShouldRejectWhenSessionQuotaIsExhausted() {
        authenticate("DEMO_SESSION", AuthTokenType.DEMO, "session-1");
        when(accessPolicy.requireActiveSession()).thenReturn(session());
        when(demoConfigMapper.selectById(1L)).thenReturn(config());
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(-1L);

        assertThatThrownBy(() -> new DemoAiQuotaService(redisTemplate, accessPolicy, demoConfigMapper).consume())
                .isInstanceOf(BusinessException.class)
                .hasMessage("Demo AI quota has been exhausted");
    }

    private void authenticate(String accountType, AuthTokenType tokenType, String sessionId) {
        UserEntity user = new UserEntity();
        user.setId(10L);
        user.setUsername("user");
        user.setPassword("password");
        user.setRole("USER");
        user.setAccountType(accountType);
        user.setStatus("ACTIVE");
        LoginUser loginUser = new LoginUser(user).withTokenContext(tokenType, 10L, sessionId);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    private DemoSessionEntity session() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("session-1");
        session.setAiQuota(5);
        session.setExpiresAt(LocalDateTime.now().plusMinutes(30));
        return session;
    }

    private DemoConfigEntity config() {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setDailyAiQuota(100);
        return config;
    }
}
