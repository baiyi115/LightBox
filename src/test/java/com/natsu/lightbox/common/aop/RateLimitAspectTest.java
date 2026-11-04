package com.natsu.lightbox.common.aop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.ClientIpResolver;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.ClientIpProperties;
import com.natsu.lightbox.security.LoginUser;
import java.util.List;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
class RateLimitAspectTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ProceedingJoinPoint joinPoint;

    @Mock
    private RateLimit rateLimit;

    private RateLimitAspect rateLimitAspect;
    private MockHttpServletRequest request;
    private MockHttpServletResponse response;

    @BeforeEach
    void setUp() {
        rateLimitAspect = new RateLimitAspect(redisTemplate, new ClientIpResolver(new ClientIpProperties()));
        request = new MockHttpServletRequest();
        response = new MockHttpServletResponse();
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, response));
    }

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldAllowExecutionWhenRateLimitNotExceeded() throws Throwable {
        when(rateLimit.key()).thenReturn("test-key");
        when(rateLimit.windowSeconds()).thenReturn(60);
        when(rateLimit.permits()).thenReturn(10);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), eq("60"), eq("10"), any()))
                .thenReturn(List.of(1L, 9L, 0L));
        when(joinPoint.proceed()).thenReturn("result");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("result");
        verify(joinPoint).proceed();
    }

    @Test
    void shouldThrowTooManyRequestsAndSetRetryAfterHeaderWhenExceeded() throws Throwable {
        when(rateLimit.key()).thenReturn("test-key");
        when(rateLimit.windowSeconds()).thenReturn(60);
        when(rateLimit.permits()).thenReturn(5);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), eq("60"), eq("5"), any()))
                .thenReturn(List.of(0L, 0L, 42L));

        assertThatThrownBy(() -> rateLimitAspect.around(joinPoint, rateLimit))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getCode()).isEqualTo(ResultCode.TOO_MANY_REQUESTS.getCode());
                    assertThat(be.getMessage()).contains("42 seconds");
                });

        assertThat(response.getHeader("Retry-After")).isEqualTo("42");
    }

    @Test
    void shouldFailOpenWhenRedisThrowsException() throws Throwable {
        when(rateLimit.key()).thenReturn("test-key");
        when(rateLimit.windowSeconds()).thenReturn(60);
        when(rateLimit.permits()).thenReturn(10);
        when(redisTemplate.execute(any(DefaultRedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RuntimeException("Redis connection error"));
        when(joinPoint.proceed()).thenReturn("pass-through");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("pass-through");
        verify(joinPoint).proceed();
    }

    @Test
    void shouldResolveRightmostUntrustedIpFromForwardedChain() throws Throwable {
        request.addHeader("X-Forwarded-For", "203.0.113.195, 198.51.100.1");
        when(rateLimit.key()).thenReturn("ip-check");
        when(rateLimit.windowSeconds()).thenReturn(10);
        when(rateLimit.permits()).thenReturn(5);
        when(redisTemplate.execute(
                        any(DefaultRedisScript.class),
                        eq(List.of("lightbox:ratelimit:ip-check:198.51.100.1")),
                        any(),
                        any(),
                        any()))
                .thenReturn(List.of(1L, 4L, 0L));
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("ok");
    }

    @Test
    void shouldIgnoreForwardedHeaderWhenRemoteAddrIsNotTrusted() throws Throwable {
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        request.setRemoteAddr("192.168.1.100");
        when(rateLimit.key()).thenReturn("ip-check");
        when(rateLimit.windowSeconds()).thenReturn(10);
        when(rateLimit.permits()).thenReturn(5);
        when(redisTemplate.execute(
                        any(DefaultRedisScript.class),
                        eq(List.of("lightbox:ratelimit:ip-check:192.168.1.100")),
                        any(),
                        any(),
                        any()))
                .thenReturn(List.of(1L, 4L, 0L));
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("ok");
    }

    @Test
    void shouldFallbackToRemoteAddrWhenForwardedIpIsMalformed() throws Throwable {
        request.addHeader("X-Forwarded-For", "malicious-header-with-\r\n-injection");
        request.setRemoteAddr("192.168.1.100");
        when(rateLimit.key()).thenReturn("ip-check");
        when(rateLimit.windowSeconds()).thenReturn(10);
        when(rateLimit.permits()).thenReturn(5);
        when(redisTemplate.execute(
                        any(DefaultRedisScript.class),
                        eq(List.of("lightbox:ratelimit:ip-check:192.168.1.100")),
                        any(),
                        any(),
                        any()))
                .thenReturn(List.of(1L, 4L, 0L));
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("ok");
    }

    @Test
    void shouldPreferUserIdWhenAuthenticated() throws Throwable {
        UserEntity entity = new UserEntity();
        entity.setId(1001L);
        entity.setUsername("testuser");
        entity.setEmail("user@test.com");
        entity.setPassword("secret");
        entity.setRole("USER");
        entity.setStatus("ACTIVE");
        LoginUser user = new LoginUser(entity);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));

        when(rateLimit.key()).thenReturn("user-check");
        when(rateLimit.windowSeconds()).thenReturn(30);
        when(rateLimit.permits()).thenReturn(15);
        when(redisTemplate.execute(
                        any(DefaultRedisScript.class),
                        eq(List.of("lightbox:ratelimit:user-check:1001")),
                        any(),
                        any(),
                        any()))
                .thenReturn(List.of(1L, 14L, 0L));
        when(joinPoint.proceed()).thenReturn("ok");

        Object result = rateLimitAspect.around(joinPoint, rateLimit);

        assertThat(result).isEqualTo("ok");
    }
}
