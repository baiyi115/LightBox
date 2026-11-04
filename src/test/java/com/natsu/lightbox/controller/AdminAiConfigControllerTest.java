package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.AdminAiConfigTestRequest;
import com.natsu.lightbox.dto.AdminAiConfigUpdateRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.AiConfigService;
import com.natsu.lightbox.vo.AdminAiConfigResponse;
import com.natsu.lightbox.vo.AdminAiConfigTestResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;

@ExtendWith(MockitoExtension.class)
class AdminAiConfigControllerTest {

    @Mock
    private AiConfigService aiConfigService;

    @Test
    void controllerShouldRequireAdminRole() {
        PreAuthorize annotation = AdminAiConfigController.class.getAnnotation(PreAuthorize.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    void getConfigShouldReturnServiceResponse() {
        AdminAiConfigController controller = new AdminAiConfigController(aiConfigService);
        AdminAiConfigResponse expected = AdminAiConfigResponse.builder()
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-****1234")
                .configured(true)
                .model("gpt-4o-mini")
                .enabled(true)
                .dailyFreeQuota(50)
                .updatedBy(1L)
                .updatedAt(LocalDateTime.now())
                .build();
        when(aiConfigService.getAdminConfig()).thenReturn(expected);

        assertThat(controller.getConfig().getData()).isSameAs(expected);
        verify(aiConfigService).getAdminConfig();
    }

    @Test
    void updateConfigShouldPassActorUserIdAndRequest() {
        AdminAiConfigController controller = new AdminAiConfigController(aiConfigService);
        AdminAiConfigUpdateRequest request = AdminAiConfigUpdateRequest.builder()
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-new-key")
                .model("gpt-4o-mini")
                .embeddingModel("text-embedding-3-small")
                .vectorSearchEnabled(true)
                .enabled(true)
                .dailyFreeQuota(100)
                .build();
        AdminAiConfigResponse response = AdminAiConfigResponse.builder().build();
        when(aiConfigService.updateConfig(99L, request)).thenReturn(response);

        try (MockedStatic<SecurityUtils> security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getActorUserId).thenReturn(99L);
            assertThat(controller.updateConfig(request).getData()).isSameAs(response);
        }

        verify(aiConfigService).updateConfig(99L, request);
    }

    @Test
    void testConnectionShouldPassRequestToService() {
        AdminAiConfigController controller = new AdminAiConfigController(aiConfigService);
        AdminAiConfigTestRequest request = AdminAiConfigTestRequest.builder()
                .baseUrl("https://api.openai.com/v1")
                .apiKey("sk-test")
                .model("gpt-4o-mini")
                .build();
        AdminAiConfigTestResponse response = AdminAiConfigTestResponse.builder()
                .success(true)
                .message("Connected successfully")
                .latencyMs(120L)
                .build();
        when(aiConfigService.testConnection(request)).thenReturn(response);

        assertThat(controller.testConnection(request).getData()).isSameAs(response);
        verify(aiConfigService).testConnection(request);
    }
}
