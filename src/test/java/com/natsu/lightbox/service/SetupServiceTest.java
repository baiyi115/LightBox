package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.SetupAdminRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.SiteConfigMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.UserProfileResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class SetupServiceTest {

    @Mock
    private UserMapper userMapper;

    @Mock
    private SiteConfigMapper siteConfigMapper;

    private PasswordEncoder passwordEncoder;
    private SetupService setupService;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        setupService = new SetupService(userMapper, siteConfigMapper, passwordEncoder);
    }

    @Test
    void needsSetupWhenNoAdmin() {
        when(userMapper.selectCount(any())).thenReturn(0L);
        assertThat(setupService.needsSetup()).isTrue();
    }

    @Test
    void needsSetupFalseWhenAdminExists() {
        when(userMapper.selectCount(any())).thenReturn(1L);
        assertThat(setupService.needsSetup()).isFalse();
    }

    @Test
    void initializeAdminCreatesAdminUser() {
        when(siteConfigMapper.lockById(1L)).thenReturn(1L);
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(userMapper.insert(any(UserEntity.class))).thenAnswer(inv -> {
            UserEntity e = inv.getArgument(0);
            e.setId(9L);
            return 1;
        });

        SetupAdminRequest request = new SetupAdminRequest();
        request.setUsername("admin");
        request.setEmail("admin@example.com");
        request.setPassword("password12345");

        UserProfileResponse profile = setupService.initializeAdmin(request);

        assertThat(profile.getId()).isEqualTo(9L);
        assertThat(profile.getUsername()).isEqualTo("admin");
        assertThat(profile.getRole()).isEqualTo(UserRole.ADMIN.name());

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(captor.capture());
        UserEntity saved = captor.getValue();
        assertThat(saved.getRole()).isEqualTo(UserRole.ADMIN.name());
        assertThat(saved.getAccountType()).isEqualTo(UserAccountType.NORMAL.name());
        assertThat(saved.getStatus()).isEqualTo(UserStatus.ACTIVE.name());
        assertThat(passwordEncoder.matches("password12345", saved.getPassword()))
                .isTrue();
        verify(siteConfigMapper).lockById(1L);
    }

    @Test
    void initializeAdminRejectsWhenAdminExists() {
        when(siteConfigMapper.lockById(1L)).thenReturn(1L);
        when(userMapper.selectCount(any())).thenReturn(1L);
        SetupAdminRequest request = new SetupAdminRequest();
        request.setUsername("admin");
        request.setEmail("admin@example.com");
        request.setPassword("password12345");

        assertThatThrownBy(() -> setupService.initializeAdmin(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ResultCode.CONFLICT.getCode());
        verify(userMapper, never()).insert(any(UserEntity.class));
    }

    @Test
    void initializeAdminRejectsDuplicateUsername() {
        when(siteConfigMapper.lockById(1L)).thenReturn(1L);
        when(userMapper.selectCount(any())).thenReturn(0L, 1L);
        SetupAdminRequest request = new SetupAdminRequest();
        request.setUsername("admin");
        request.setEmail("admin@example.com");
        request.setPassword("password12345");

        assertThatThrownBy(() -> setupService.initializeAdmin(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ResultCode.CONFLICT.getCode());
        verify(userMapper, never()).insert(any(UserEntity.class));
    }

    @Test
    void initializeAdminRejectsWhenSiteConfigMissing() {
        when(siteConfigMapper.lockById(1L)).thenReturn(null);
        SetupAdminRequest request = new SetupAdminRequest();
        request.setUsername("admin");
        request.setEmail("admin@example.com");
        request.setPassword("password12345");

        assertThatThrownBy(() -> setupService.initializeAdmin(request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ResultCode.INTERNAL_SERVER_ERROR.getCode());
        verify(userMapper, never()).insert(any(UserEntity.class));
    }
}
