package com.natsu.lightbox.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.mapper.AuthRevocationMapper;
import com.natsu.lightbox.mapper.AuthRevocationRow;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class UserTokenRevocationRegistryTest {

    private static final String KEY = "lightbox:security:tokens-revoked-before:1";

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private JwtProperties jwtProperties;

    private UserTokenRevocationRegistry registry;

    @BeforeEach
    void setUp() {
        lenient().when(jwtProperties.getAccessTokenTtl()).thenReturn(Duration.ofHours(12));
        registry = new UserTokenRevocationRegistry(stringRedisTemplate, jwtProperties);
    }

    @Test
    void isRevokedShouldReturnTrueForTokenIssuedBeforeBoundary() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        long now = System.currentTimeMillis();
        when(valueOperations.get(KEY)).thenReturn(String.valueOf(now));

        assertThat(registry.isRevoked(1L, Instant.ofEpochMilli(now - 10_000))).isTrue();
    }

    @Test
    void isRevokedShouldReturnFalseForTokenIssuedAfterBoundary() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        long now = System.currentTimeMillis();
        when(valueOperations.get(KEY)).thenReturn(String.valueOf(now));

        assertThat(registry.isRevoked(1L, Instant.ofEpochMilli(now + 10_000))).isFalse();
    }

    @Test
    void isRevokedShouldReturnFalseWhenNoBoundaryRecorded() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(KEY)).thenReturn(null);

        assertThat(registry.isRevoked(1L, Instant.now())).isFalse();
    }

    @Test
    void isRevokedShouldFailOpenWhenRedisIsUnavailable() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(KEY)).thenThrow(new IllegalStateException("redis down"));

        assertThat(registry.isRevoked(1L, Instant.now())).isFalse();
    }

    @Test
    void revokeShouldStoreBoundaryWithTtlBeyondAccessTokenLifetime() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        registry.revokeTokensIssuedBefore(1L);

        org.mockito.Mockito.verify(valueOperations)
                .set(eq(KEY), anyString(), eq(Duration.ofHours(12).plus(Duration.ofMinutes(5))));
    }

    @Test
    void combinedCheckShouldRejectBlacklistedTokenInTheSameLookup() {
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.multiGet(anyList())).thenReturn(java.util.Arrays.asList("1", null));

        assertThat(registry.isRevoked("jti-1", 1L, Instant.now())).isTrue();
    }

    @Test
    void combinedCheckShouldRejectTokenIssuedBeforeTheBoundary() {
        long now = System.currentTimeMillis();
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.multiGet(anyList())).thenReturn(java.util.Arrays.asList(null, String.valueOf(now)));

        assertThat(registry.isRevoked("jti-1", 1L, Instant.ofEpochMilli(now - 10_000)))
                .isTrue();
        assertThat(registry.isRevoked("jti-1", 1L, Instant.ofEpochMilli(now + 10_000)))
                .isFalse();
    }

    @Test
    void combinedCheckShouldAnswerBothQuestionsFromOneMapperQuery() {
        AuthRevocationMapper mapper = mock(AuthRevocationMapper.class);
        when(mapper.findActive(anyList(), any())).thenReturn(List.of(tokenRevocationRow("jti-1")));
        registry = new UserTokenRevocationRegistry(stringRedisTemplate, jwtProperties, mapper);

        assertThat(registry.isRevoked("jti-1", 1L, Instant.now())).isTrue();
    }

    private static AuthRevocationRow tokenRevocationRow(String tokenId) {
        AuthRevocationRow row = new AuthRevocationRow();
        row.setRevocationKey(TokenBlacklist.KEY_PREFIX + tokenId);
        row.setBoundaryMs(1L);
        return row;
    }
}
