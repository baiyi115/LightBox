package com.natsu.lightbox.it;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.natsu.lightbox.controller.UserController;
import com.natsu.lightbox.security.SecurityConfig;
import com.natsu.lightbox.service.UserService;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.vo.UserAiQuotaResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * HTTP-layer tests for /api/users/me: profile read, AI quota and password
 * change, through the real security filter chain.
 */
@WebMvcTest(UserController.class)
@ActiveProfiles("test")
@Import({SecurityConfig.class, SecuritySliceTestConfig.class})
class UserControllerHttpTest extends AuthenticatedWebTest {

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private UserAiQuotaService userAiQuotaService;

    @Test
    void getCurrentUserShouldReturnProfile() throws Exception {
        when(userService.getCurrentUser())
                .thenReturn(UserProfileResponse.builder()
                        .id(1L)
                        .username("natsu")
                        .email("natsu@example.com")
                        .role("USER")
                        .build());

        mockMvc.perform(get("/api/users/me").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("natsu"))
                .andExpect(jsonPath("$.data.role").value("USER"));
    }

    @Test
    void getCurrentUserWithoutTokenShouldReturn401() throws Exception {
        mockMvc.perform(get("/api/users/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void getAiQuotaShouldReturnQuota() throws Exception {
        when(userAiQuotaService.getQuota(1L))
                .thenReturn(UserAiQuotaResponse.builder()
                        .dailyQuota(50)
                        .usedCount(3)
                        .remainingQuota(47)
                        .unlimited(false)
                        .build());

        mockMvc.perform(get("/api/users/me/ai-quota").header("Authorization", authHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dailyQuota").value(50))
                .andExpect(jsonPath("$.data.remainingQuota").value(47));
    }

    @Test
    void changePasswordShouldSucceed() throws Exception {
        mockMvc.perform(put("/api/users/me/password")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"old123\",\"newPassword\":\"new123456\"}"))
                .andExpect(status().isOk());

        verify(userService).changePassword(any());
    }

    @Test
    void changePasswordWithBlankCurrentShouldReturn400() throws Exception {
        mockMvc.perform(put("/api/users/me/password")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"\",\"newPassword\":\"new123456\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void changePasswordWithWrongCurrentShouldReturn401() throws Exception {
        org.mockito.Mockito.doThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.UNAUTHORIZED, "当前密码错误"))
                .when(userService)
                .changePassword(any());

        mockMvc.perform(put("/api/users/me/password")
                        .header("Authorization", authHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"wrong\",\"newPassword\":\"new123456\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    private static <T> T any() {
        return org.mockito.ArgumentMatchers.any();
    }
}
