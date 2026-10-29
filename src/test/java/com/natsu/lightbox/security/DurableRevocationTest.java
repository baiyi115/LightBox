package com.natsu.lightbox.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.natsu.lightbox.mapper.AuthRevocationMapper;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.*;

class DurableRevocationTest {
    @Test
    void logoutRemainsRevokedAfterRedisLossAndServiceRecreation() {
        var database = mock(AuthRevocationMapper.class);
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new IllegalStateException("cache lost"));
        var blacklist = new TokenBlacklist(redis, database);
        blacklist.revoke("token", Duration.ofMinutes(10));
        verify(database).save(eq("lightbox:security:jwt-blacklist:token"), eq(1L), any());
        when(database.find(eq("lightbox:security:jwt-blacklist:token"), any())).thenReturn(1L);
        assertThat(new TokenBlacklist(redis, database).isRevoked("token")).isTrue();
    }

    @Test
    void credentialBoundaryRemainsEffectiveWithEmptyRedis() {
        var database = mock(AuthRevocationMapper.class);
        var redis = mock(StringRedisTemplate.class);
        var properties = new JwtProperties();
        long boundary = System.currentTimeMillis();
        when(database.find(anyString(), any())).thenReturn(boundary);
        var registry = new UserTokenRevocationRegistry(redis, properties, database);
        assertThat(registry.isRevoked(1L, Instant.ofEpochMilli(boundary - 10000))).isTrue();
        assertThat(registry.isRevoked(1L, Instant.ofEpochMilli(boundary + 10000))).isFalse();
        verifyNoInteractions(redis);
    }

    @Test
    void unavailableAuthorityMustNotAcceptUnknownRevocationState() {
        var database = mock(AuthRevocationMapper.class);
        when(database.find(anyString(), any()))
                .thenThrow(new IllegalStateException("database offline"));
        assertThatThrownBy(
                        () ->
                                new TokenBlacklist(mock(StringRedisTemplate.class), database)
                                        .isRevoked("token"))
                .isInstanceOf(IllegalStateException.class);
    }
}
