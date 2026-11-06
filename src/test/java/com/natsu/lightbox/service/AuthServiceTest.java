package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.LoginRequest;
import com.natsu.lightbox.dto.RegisterRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.JwtProperties;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LoginAttemptLimiter;
import com.natsu.lightbox.security.TokenBlacklist;
import com.natsu.lightbox.vo.LoginResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private LoginAttemptLimiter loginAttemptLimiter;

    @Mock
    private SiteConfigService siteConfigService;

    @Mock
    private TokenBlacklist tokenBlacklist;

    private AuthService authService;
    private JwtTokenProvider jwtTokenProvider;
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        JwtProperties jwtProperties = new JwtProperties();
        jwtProperties.setSecret("lightboxtestsecretkeylightboxtestsecretkey123456");
        jwtTokenProvider = new JwtTokenProvider(jwtProperties);
        passwordEncoder = new BCryptPasswordEncoder();
        authService = new AuthService(
                userMapper, passwordEncoder, jwtTokenProvider, loginAttemptLimiter, siteConfigService, tokenBlacklist);
    }

    @Test
    void registerShouldCreateUser() {
        when(siteConfigService.isRegistrationEnabled()).thenReturn(true);
        RegisterRequest request = new RegisterRequest();
        request.setUsername("natsu");
        request.setPassword("123456");
        request.setEmail("natsu@test.com");

        when(userMapper.insert(any(UserEntity.class))).thenAnswer(invocation -> {
            UserEntity entity = invocation.getArgument(0);
            entity.setId(1L);
            return 1;
        });

        UserProfileResponse response = authService.register(request);

        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getUsername()).isEqualTo("natsu");
        assertThat(response.getEmail()).isEqualTo("natsu@test.com");
        verify(userMapper, never()).selectCount(any());
    }

    @Test
    void registerShouldReportDatabaseUniqueConflict() {
        when(siteConfigService.isRegistrationEnabled()).thenReturn(true);
        RegisterRequest request = new RegisterRequest();
        request.setUsername("natsu");
        request.setPassword("123456");
        request.setEmail("natsu@test.com");
        when(userMapper.insert(any(UserEntity.class))).thenThrow(new DuplicateKeyException("duplicate"));

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Username or email is already registered");
        verify(userMapper, never()).selectCount(any());
    }

    @Test
    void loginShouldReturnJwtToken() {
        LoginRequest request = new LoginRequest();
        request.setUsername("natsu");
        request.setPassword("123456");

        UserEntity userEntity = new UserEntity();
        userEntity.setId(1L);
        userEntity.setUsername("natsu");
        userEntity.setEmail("natsu@test.com");
        userEntity.setPassword(passwordEncoder.encode("123456"));
        userEntity.setRole("USER");
        userEntity.setAccountType("NORMAL");
        userEntity.setStatus("ACTIVE");
        when(userMapper.selectOne(any())).thenReturn(userEntity);

        LoginResponse response = authService.login(request);

        assertThat(response.getAccessToken()).isNotBlank();
        assertThat(response.getUser().getUsername()).isEqualTo("natsu");
        verify(loginAttemptLimiter).clear("natsu");
    }

    @Test
    void loginShouldRejectWrongPassword() {
        LoginRequest request = new LoginRequest();
        request.setUsername("natsu");
        request.setPassword("wrong");

        UserEntity userEntity = new UserEntity();
        userEntity.setId(1L);
        userEntity.setUsername("natsu");
        userEntity.setPassword(passwordEncoder.encode("123456"));
        userEntity.setRole("USER");
        userEntity.setAccountType("NORMAL");
        userEntity.setStatus("ACTIVE");
        when(userMapper.selectOne(any())).thenReturn(userEntity);

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Username or password is incorrect");
        verify(loginAttemptLimiter).recordFailure("natsu");
    }

    @Test
    void loginShouldRejectWhenRateLimitExceeded() {
        LoginRequest request = new LoginRequest();
        request.setUsername("natsu");
        request.setPassword("123456");
        doThrow(new BusinessException(
                        com.natsu.lightbox.common.ResultCode.TOO_MANY_REQUESTS,
                        "Too many failed login attempts, please try again later"))
                .when(loginAttemptLimiter)
                .checkAllowed("natsu");

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Too many failed login attempts, please try again later");
    }

    @Test
    void logoutShouldRevokeValidToken() {
        UserEntity userEntity = new UserEntity();
        userEntity.setId(1L);
        userEntity.setUsername("natsu");
        userEntity.setEmail("natsu@test.com");
        userEntity.setRole("USER");
        userEntity.setAccountType("NORMAL");
        userEntity.setStatus("ACTIVE");
        String token = jwtTokenProvider.generateToken(new com.natsu.lightbox.security.LoginUser(userEntity));

        authService.logout(token);

        verify(tokenBlacklist).revoke(any(), any(Duration.class));
    }

    @Test
    void logoutShouldIgnoreBlankToken() {
        authService.logout("   ");
        verifyNoInteractions(tokenBlacklist);
    }

    @Test
    void logoutShouldIgnoreInvalidToken() {
        authService.logout("not-a-jwt");
        verifyNoInteractions(tokenBlacklist);
    }
}
