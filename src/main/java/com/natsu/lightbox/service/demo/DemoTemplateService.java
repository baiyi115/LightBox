package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.DemoWorkspaceTokenResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoTemplateService {

    private static final long CONFIG_ID = 1L;
    private static final Duration TEMPLATE_TOKEN_TTL = Duration.ofHours(8);

    private final DemoConfigMapper demoConfigMapper;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    public DemoTemplateService(DemoConfigMapper demoConfigMapper,
                               UserMapper userMapper,
                               PasswordEncoder passwordEncoder,
                               JwtTokenProvider jwtTokenProvider) {
        this.demoConfigMapper = demoConfigMapper;
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoWorkspaceTokenResponse createSession(Long actorUserId) {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }

        UserEntity templateUser = null;
        if (config.getTemplateUserId() != null) {
            templateUser = userMapper.selectById(config.getTemplateUserId());
        }
        if (templateUser == null) {
            templateUser = createTemplateUser(actorUserId);
            config.setTemplateUserId(templateUser.getId());
            config.setUpdatedBy(actorUserId);
            config.setUpdatedAt(LocalDateTime.now());
            demoConfigMapper.updateById(config);
        }

        LocalDateTime expiresAt = LocalDateTime.now().plus(TEMPLATE_TOKEN_TTL);
        String token = jwtTokenProvider.generateToken(
            new LoginUser(templateUser), AuthTokenType.TEMPLATE, TEMPLATE_TOKEN_TTL, actorUserId, null);
        return new DemoWorkspaceTokenResponse(token, "Bearer", templateUser.getId(), expiresAt);
    }

    private UserEntity createTemplateUser(Long actorUserId) {
        UserEntity user = new UserEntity();
        user.setUsername("__demo_template__");
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setEmail("demo-template@internal.lightbox");
        user.setRole(UserRole.USER.name());
        user.setAccountType(UserAccountType.DEMO_TEMPLATE.name());
        user.setStatus(UserStatus.ACTIVE.name());
        user.setCreatedBy(actorUserId);
        user.setCreatedAt(LocalDateTime.now());
        userMapper.insert(user);
        return user;
    }
}
