package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

class UserServiceTest {

    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(mock(com.natsu.lightbox.mapper.UserMapper.class), mock(PasswordEncoder.class));

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setEmail("natsu@test.com");
        user.setPassword("pwd");
        user.setRole("USER");
        user.setAccountType("NORMAL");
        user.setStatus("ACTIVE");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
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
}
