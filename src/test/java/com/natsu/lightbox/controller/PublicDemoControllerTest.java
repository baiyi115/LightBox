package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.service.demo.DemoPreviewCodeService;
import com.natsu.lightbox.service.demo.DemoSessionService;
import com.natsu.lightbox.service.demo.DemoWorkspacePoolService;
import com.natsu.lightbox.vo.DemoConfigResponse;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(MockitoExtension.class)
class PublicDemoControllerTest {

    @Mock
    private DemoConfigService demoConfigService;

    @Mock
    private DemoSessionService demoSessionService;

    @Mock
    private DemoPreviewCodeService previewCodeService;

    @Mock
    private DemoWorkspacePoolService poolService;

    @Test
    void statusShouldNotExposeInternalTemplateOrReleaseIds() {
        DemoConfigResponse config = new DemoConfigResponse(
                true,
                true,
                10L,
                20L,
                "Demo",
                "Temporary",
                "welcome",
                List.of("Summarize"),
                Map.of("NOTE_EDIT", true),
                60,
                10,
                5,
                50,
                LocalDateTime.now());
        when(demoConfigService.getConfig()).thenReturn(config);

        Object status = controller().status().getData();

        assertThat(status).hasNoNullFieldsOrPropertiesExcept("defaultNoteKey");
        assertThat(status).extracting("available", "title", "notice").containsExactly(true, "Demo", "Temporary");
        assertThat(status.getClass().getDeclaredFields())
                .extracting(java.lang.reflect.Field::getName)
                .doesNotContain("templateUserId", "publishedReleaseId");
    }

    @Test
    void createSessionShouldUseResolvedClientIp() {
        DemoSessionResponse response = new DemoSessionResponse(
                "session", "token", "Bearer", LocalDateTime.now().plusHours(1), 1L, 5, Map.of("NOTE_EDIT", true));
        when(demoSessionService.createPublicSession("203.0.113.8")).thenReturn(response);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "203.0.113.8");

        assertThat(controller().createSession(request).getData()).isSameAs(response);
    }

    @Test
    void createSessionShouldIgnoreForwardedHeaderFromUntrustedRemoteAddr() {
        DemoSessionResponse response = new DemoSessionResponse(
                "session", "token", "Bearer", LocalDateTime.now().plusHours(1), 1L, 5, Map.of("NOTE_EDIT", true));
        when(demoSessionService.createPublicSession("198.51.100.7")).thenReturn(response);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.7");
        request.addHeader("X-Forwarded-For", "1.2.3.4");

        assertThat(controller().createSession(request).getData()).isSameAs(response);
    }

    private PublicDemoController controller() {
        return new PublicDemoController(
                demoConfigService,
                demoSessionService,
                previewCodeService,
                poolService,
                new com.natsu.lightbox.common.ClientIpResolver(new com.natsu.lightbox.security.ClientIpProperties()));
    }
}
