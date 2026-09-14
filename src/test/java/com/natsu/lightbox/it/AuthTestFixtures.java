package com.natsu.lightbox.it;

import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.JwtProperties;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LoginUser;
import java.time.Duration;

/**
 * Shared fixture for MockMvc API tests: builds a real signed JWT for a user so
 * tests exercise the actual security filter chain instead of stubbing it.
 */
public final class AuthTestFixtures {

    private AuthTestFixtures() {
    }

    public static final String TEST_JWT_SECRET = "test-secret-0123456789abcdef0123456789abcdef";

    public static JwtTokenProvider tokenProvider() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(TEST_JWT_SECRET);
        properties.setAccessTokenTtl(Duration.ofHours(1));
        return new JwtTokenProvider(properties);
    }

    public static UserEntity userEntity(Long id, String username, String role) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setUsername(username);
        user.setEmail(username + "@example.com");
        user.setPassword("$2a$10$not-a-real-hash-but-fine-for-tests");
        user.setRole(role);
        user.setStatus("ACTIVE");
        user.setAccountType("NORMAL");
        return user;
    }

    public static LoginUser loginUser(Long id, String username, String role) {
        return new LoginUser(userEntity(id, username, role));
    }

    public static String bearerToken(JwtTokenProvider provider, Long id, String username, String role) {
        return provider.generateToken(loginUser(id, username, role));
    }

    public static String bearerToken(JwtTokenProvider provider, LoginUser loginUser) {
        return provider.generateToken(loginUser, AuthTokenType.USER, Duration.ofHours(1),
            loginUser.getUserId(), null);
    }
}
