package com.natsu.lightbox.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.LoginRequest;
import com.natsu.lightbox.dto.RegisterRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LoginAttemptLimiter;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.TokenBlacklist;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.LoginResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class AuthService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final LoginAttemptLimiter loginAttemptLimiter;
    private final SiteConfigService siteConfigService;
    private final TokenBlacklist tokenBlacklist;

    public AuthService(
            UserMapper userMapper,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            LoginAttemptLimiter loginAttemptLimiter,
            SiteConfigService siteConfigService,
            TokenBlacklist tokenBlacklist) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.loginAttemptLimiter = loginAttemptLimiter;
        this.siteConfigService = siteConfigService;
        this.tokenBlacklist = tokenBlacklist;
    }

    public UserProfileResponse register(RegisterRequest request) {
        if (!siteConfigService.isRegistrationEnabled()) {
            throw new BusinessException(ResultCode.FORBIDDEN, "Registration is disabled");
        }
        boolean usernameExists = userMapper.selectCount(
                        new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, request.getUsername()))
                > 0;

        boolean emailExists = userMapper.selectCount(
                        new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getEmail, request.getEmail()))
                > 0;
        // One unified message for both cases so responses cannot be used to probe
        // which usernames or emails are already registered.
        if (usernameExists || emailExists) {
            throw new BusinessException(ResultCode.CONFLICT, "Username or email is already registered");
        }

        UserEntity userEntity = new UserEntity();
        userEntity.setUsername(request.getUsername());
        userEntity.setPassword(passwordEncoder.encode(request.getPassword()));
        userEntity.setEmail(request.getEmail());
        userEntity.setRole(UserRole.USER.name());
        userEntity.setAccountType(UserAccountType.NORMAL.name());
        userEntity.setStatus(UserStatus.ACTIVE.name());
        userEntity.setCreatedAt(LocalDateTime.now());
        userMapper.insert(userEntity);
        return toUserProfile(userEntity);
    }

    public LoginResponse login(LoginRequest request) {
        loginAttemptLimiter.checkAllowed(request.getUsername());
        UserEntity userEntity = userMapper.selectOne(
                new LambdaQueryWrapper<UserEntity>().eq(UserEntity::getUsername, request.getUsername()));
        if (userEntity == null || !passwordEncoder.matches(request.getPassword(), userEntity.getPassword())) {
            loginAttemptLimiter.recordFailure(request.getUsername());
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Username or password is incorrect");
        }
        if (UserAccountType.from(userEntity.getAccountType()) != UserAccountType.NORMAL
                || UserStatus.from(userEntity.getStatus()) != UserStatus.ACTIVE) {
            loginAttemptLimiter.recordFailure(request.getUsername());
            throw new BusinessException(ResultCode.UNAUTHORIZED, "Username or password is incorrect");
        }

        loginAttemptLimiter.clear(request.getUsername());
        String token = jwtTokenProvider.generateToken(new LoginUser(userEntity));
        return LoginResponse.builder()
                .accessToken(token)
                .tokenType("Bearer")
                .user(toUserProfile(userEntity))
                .build();
    }

    /**
     * Revokes the presented access token by adding its {@code jti} to the blacklist
     * until it would have expired. Invalid or already-expired tokens are ignored so
     * logout is always idempotent and never surfaces an error to the caller.
     */
    public void logout(String token) {
        if (!StringUtils.hasText(token)) {
            return;
        }
        try {
            JwtTokenProvider.TokenContext context = jwtTokenProvider.getTokenContext(token);
            Instant expiresAt = context.expiresAt();
            if (expiresAt == null) {
                return;
            }
            tokenBlacklist.revoke(context.tokenId(), Duration.between(Instant.now(), expiresAt));
        } catch (Exception ex) {
            log.debug("Ignoring logout with invalid token", ex);
        }
    }

    private UserProfileResponse toUserProfile(UserEntity userEntity) {
        return UserProfileResponse.builder()
                .id(userEntity.getId())
                .username(userEntity.getUsername())
                .email(userEntity.getEmail())
                .role(UserRole.from(userEntity.getRole()).name())
                .accountType(UserAccountType.from(userEntity.getAccountType()).name())
                .build();
    }
}
