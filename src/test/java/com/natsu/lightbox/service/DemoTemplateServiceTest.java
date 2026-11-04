package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.JwtProperties;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.service.demo.DemoTemplateService;
import com.natsu.lightbox.vo.DemoWorkspaceTokenResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DemoTemplateServiceTest {

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @Mock
    private UserMapper userMapper;

    private JwtTokenProvider jwtTokenProvider;
    private DemoTemplateService demoTemplateService;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret("lightboxtestsecretkeylightboxtestsecretkey123456");
        jwtTokenProvider = new JwtTokenProvider(properties);
        demoTemplateService =
                new DemoTemplateService(demoConfigMapper, userMapper, new BCryptPasswordEncoder(), jwtTokenProvider);
    }

    @Test
    void createSessionShouldCreateTemplateUserOnceAndIssueScopedToken() {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(userMapper.insert(any(UserEntity.class))).thenAnswer(invocation -> {
            UserEntity user = invocation.getArgument(0);
            user.setId(42L);
            return 1;
        });

        DemoWorkspaceTokenResponse response = demoTemplateService.createSession(7L);

        ArgumentCaptor<UserEntity> userCaptor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(userCaptor.capture());
        assertThat(userCaptor.getValue().getAccountType()).isEqualTo(UserAccountType.DEMO_TEMPLATE.name());
        assertThat(config.getTemplateUserId()).isEqualTo(42L);
        assertThat(response.userId()).isEqualTo(42L);
        JwtTokenProvider.TokenContext context = jwtTokenProvider.getTokenContext(response.accessToken());
        assertThat(context.tokenType()).isEqualTo(AuthTokenType.TEMPLATE);
        assertThat(context.actorUserId()).isEqualTo(7L);
    }

    @Test
    void createSessionShouldReuseExistingTemplateUser() {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setTemplateUserId(42L);
        UserEntity user = templateUser();
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(userMapper.selectById(42L)).thenReturn(user);

        DemoWorkspaceTokenResponse response = demoTemplateService.createSession(7L);

        assertThat(response.userId()).isEqualTo(42L);
        verify(userMapper, never()).insert(any(UserEntity.class));
        verify(demoConfigMapper, never()).updateById(any(DemoConfigEntity.class));
    }

    private UserEntity templateUser() {
        UserEntity user = new UserEntity();
        user.setId(42L);
        user.setUsername("__demo_template__");
        user.setPassword("disabled");
        user.setEmail("demo-template@internal.lightbox");
        user.setRole("USER");
        user.setAccountType("DEMO_TEMPLATE");
        user.setStatus("ACTIVE");
        return user;
    }
}
