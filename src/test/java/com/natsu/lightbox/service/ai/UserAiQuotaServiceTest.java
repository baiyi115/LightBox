package com.natsu.lightbox.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.vo.UserAiQuotaResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class UserAiQuotaServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private AiConfigService aiConfigService;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private UserAiQuotaService quotaService;

    @BeforeEach
    void setUp() {
        quotaService = new UserAiQuotaService(redisTemplate, aiConfigService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void adminUserShouldBypassQuotaConsumption() {
        authenticate("ADMIN", "NORMAL", AuthTokenType.USER);

        quotaService.consume(1L);

        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void demoSessionUserShouldBypassUserQuotaConsumption() {
        authenticate("USER", "DEMO_SESSION", AuthTokenType.DEMO);

        quotaService.consume(1L);

        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void unlimitedQuotaConfigShouldNotCallRedis() {
        authenticate("USER", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(0).build());

        quotaService.consume(1L);

        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void shouldConsumeQuotaSuccessfullyWhenWithinLimit() {
        authenticate("USER", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(50).build());
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(1L);

        quotaService.consume(10L);

        verify(redisTemplate).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    void shouldThrowExceptionWhenQuotaIsExhausted() {
        authenticate("USER", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(50).build());
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(-1L);

        assertThatThrownBy(() -> quotaService.consume(10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("今日免费 AI 调用额度已用尽");
    }

    @Test
    void shouldFailOpenWhenRedisThrowsException() {
        authenticate("USER", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(50).build());
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RuntimeException("Redis timeout"));

        // Should not throw
        quotaService.consume(10L);
    }

    @Test
    void getQuotaShouldReturnUnlimitedForAdminOrZeroLimit() {
        authenticate("ADMIN", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(50).build());
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(any())).thenReturn("10");

        UserAiQuotaResponse quota = quotaService.getQuota(1L);

        assertThat(quota.getUnlimited()).isTrue();
        assertThat(quota.getUsedCount()).isEqualTo(10);
        assertThat(quota.getRemainingQuota()).isNull();
    }

    @Test
    void getQuotaShouldCalculateRemainingForNormalUser() {
        authenticate("USER", "NORMAL", AuthTokenType.USER);
        when(aiConfigService.getEffectiveConfig())
                .thenReturn(EffectiveAiConfig.builder().dailyFreeQuota(50).build());
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(any())).thenReturn("15");

        UserAiQuotaResponse quota = quotaService.getQuota(10L);

        assertThat(quota.getUnlimited()).isFalse();
        assertThat(quota.getDailyQuota()).isEqualTo(50);
        assertThat(quota.getUsedCount()).isEqualTo(15);
        assertThat(quota.getRemainingQuota()).isEqualTo(35);
    }

    private void authenticate(String role, String accountType, AuthTokenType tokenType) {
        UserEntity user = new UserEntity();
        user.setId(10L);
        user.setUsername("testuser");
        user.setPassword("password");
        user.setRole(role);
        user.setAccountType(accountType);
        user.setStatus("ACTIVE");
        LoginUser loginUser = new LoginUser(user).withTokenContext(tokenType, 10L, null);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }
}
