package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.AuthController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.AuthService;
import com.natsu.lightbox.vo.LoginResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for /api/auth: /api/auth/** is permitAll in the real
 * SecurityConfig, so these exercise routing, JSON binding and bean validation
 * through the genuine filter chain without a token.
 */
@WebMvcTest(AuthController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class AuthControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private AuthService authService;

    private static final String VALID_REGISTER =
            """
        {"username":"newuser","password":"secret123","email":"new@example.com"}
        """;

    @Test
    void loginShouldReturnTokenOnSuccess() throws Exception {
        when(authService.login(any()))
                .thenReturn(LoginResponse.builder()
                        .accessToken("token-value")
                        .tokenType("Bearer")
                        .user(UserProfileResponse.builder()
                                .id(1L)
                                .username("natsu")
                                .build())
                        .build());

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"natsu\",\"password\":\"secret123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.accessToken").value("token-value"))
                .andExpect(jsonPath("$.data.user.username").value("natsu"));
    }

    @Test
    void loginWithBlankFieldsShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"\",\"password\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void loginWithMalformedJsonShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void loginWithWrongCredentialsShouldReturnBusinessError() throws Exception {
        when(authService.login(any()))
                .thenThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.UNAUTHORIZED, "用户名或密码错误"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"natsu\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void registerShouldReturnProfileOnSuccess() throws Exception {
        when(authService.register(any()))
                .thenReturn(UserProfileResponse.builder()
                        .id(10L)
                        .username("newuser")
                        .email("new@example.com")
                        .role("USER")
                        .build());

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_REGISTER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("newuser"));
    }

    @Test
    void registerWithShortUsernameShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ab\",\"password\":\"secret123\",\"email\":\"a@b.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void registerWithInvalidEmailShouldReturn400() throws Exception {
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"newuser\",\"password\":\"secret123\",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void logoutShouldPassStrippedTokenToService() throws Exception {
        mockMvc.perform(post("/api/auth/logout").header("Authorization", "Bearer token-value"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        verify(authService).logout("token-value");
    }

    @Test
    void logoutWithoutHeaderShouldStillSucceed() throws Exception {
        mockMvc.perform(post("/api/auth/logout")).andExpect(status().isOk());

        verify(authService).logout(null);
    }
}
