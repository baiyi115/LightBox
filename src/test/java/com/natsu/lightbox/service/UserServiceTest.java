package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.ChangePasswordRequest;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.UserTokenRevocationRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private UserMapper userMapper;
    private PasswordEncoder passwordEncoder;
    private UserTokenRevocationRegistry tokenRevocationRegistry;
    private UserService userService;

    @BeforeEach
    void setUp() {
        userMapper = mock(UserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        tokenRevocationRegistry = mock(UserTokenRevocationRegistry.class);
        userService = new UserService(userMapper, passwordEncoder, tokenRevocationRegistry);

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setEmail("natsu@test.com");
        user.setPassword("pwd");
        user.setRole("USER");
        user.setAccountType("NORMAL");
        user.setStatus("ACTIVE");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void getCurrentUserShouldReadFromSecurityContext() {
        var response = userService.getCurrentUser();

        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getUsername()).isEqualTo("natsu");
        assertThat(response.getEmail()).isEqualTo("natsu@test.com");
    }

    @Test
    void changePasswordShouldRevokeTokensIssuedBeforeTheChange() {
        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setPassword("old");
        when(userMapper.selectById(1L)).thenReturn(user);
        when(passwordEncoder.matches("current", "old")).thenReturn(true);
        when(passwordEncoder.encode("brand-new")).thenReturn("encoded");

        ChangePasswordRequest request = new ChangePasswordRequest();
        request.setCurrentPassword("current");
        request.setNewPassword("brand-new");
        userService.changePassword(request);

        verify(userMapper).updateById(user);
        verify(tokenRevocationRegistry).revokeTokensIssuedBefore(1L);
    }
}
