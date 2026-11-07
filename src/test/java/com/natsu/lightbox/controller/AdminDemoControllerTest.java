package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.DemoConfigUpdateRequest;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.SiteConfigService;
import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.service.demo.DemoMetricsService;
import com.natsu.lightbox.service.demo.DemoPreviewCodeService;
import com.natsu.lightbox.service.demo.DemoReleaseService;
import com.natsu.lightbox.service.demo.DemoSessionLifecycleService;
import com.natsu.lightbox.service.demo.DemoTemplateService;
import com.natsu.lightbox.vo.DemoConfigResponse;
import com.natsu.lightbox.vo.DemoReleaseResponse;
import com.natsu.lightbox.vo.DemoWorkspaceTokenResponse;
import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.prepost.PreAuthorize;

@ExtendWith(MockitoExtension.class)
class AdminDemoControllerTest {

    @Mock
    private DemoConfigService demoConfigService;

    @Mock
    private DemoTemplateService demoTemplateService;

    @Mock
    private DemoReleaseService demoReleaseService;

    @Mock
    private DemoPreviewCodeService previewCodeService;

    @Mock
    private DemoSessionLifecycleService lifecycleService;

    @Mock
    private DemoMetricsService metricsService;

    @Mock
    private com.natsu.lightbox.service.demo.DemoWorkspacePoolService poolService;

    @Mock
    private SiteConfigService siteConfigService;

    @Test
    void controllerShouldRequireAdminRole() {
        PreAuthorize annotation = AdminDemoController.class.getAnnotation(PreAuthorize.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.value()).isEqualTo("hasRole('ADMIN')");
    }

    @Test
    void updateShouldPassActorUserIdToService() {
        AdminDemoController controller = controller();
        DemoConfigUpdateRequest request =
                new DemoConfigUpdateRequest(true, "Demo", "Temporary", null, List.of(), Map.of(), 60, 10, 0, 0);
        DemoConfigResponse response = configResponse();
        when(demoConfigService.update(request, 7L)).thenReturn(response);

        try (MockedStatic<SecurityUtils> security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getActorUserId).thenReturn(7L);
            assertThat(controller.updateConfig(request).getData()).isSameAs(response);
        }

        verify(demoConfigService).update(request, 7L);
    }

    @Test
    void templateSessionEndpointShouldAlsoBeAdminProtected() throws Exception {
        Method method = AdminDemoController.class.getMethod("createTemplateSession");
        DemoWorkspaceTokenResponse token = new DemoWorkspaceTokenResponse(
                "token", "Bearer", 42L, LocalDateTime.now().plusHours(1));
        when(demoTemplateService.createSession(7L)).thenReturn(token);
        AdminDemoController controller = controller();

        try (MockedStatic<SecurityUtils> security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getActorUserId).thenReturn(7L);
            assertThat(controller.createTemplateSession().getData()).isSameAs(token);
        }

        assertThat(method.getAnnotation(org.springframework.web.bind.annotation.PostMapping.class))
                .isNotNull();
    }

    @Test
    void publishShouldPassActorUserIdToReleaseService() {
        DemoReleaseResponse release = new DemoReleaseResponse(
                4L, 2, 1, "checksum", "PUBLISHED", 7L, LocalDateTime.now(), LocalDateTime.now());
        when(demoReleaseService.publish(7L)).thenReturn(release);
        AdminDemoController controller = controller();

        try (MockedStatic<SecurityUtils> security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getActorUserId).thenReturn(7L);
            assertThat(controller.publish().getData()).isSameAs(release);
        }
    }

    private AdminDemoController controller() {
        return new AdminDemoController(
                demoConfigService,
                demoTemplateService,
                demoReleaseService,
                previewCodeService,
                lifecycleService,
                metricsService,
                poolService,
                siteConfigService);
    }

    private DemoConfigResponse configResponse() {
        return new DemoConfigResponse(
                true,
                true,
                10L,
                20L,
                "Demo",
                "Temporary",
                null,
                List.of(),
                Map.of(),
                60,
                10,
                0,
                0,
                LocalDateTime.now());
    }
}
