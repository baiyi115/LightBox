package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.service.demo.DemoAiQuotaService;
import com.natsu.lightbox.service.demo.DemoSessionLifecycleService;
import com.natsu.lightbox.service.demo.DemoSessionResetService;
import com.natsu.lightbox.vo.DemoQuotaResponse;
import com.natsu.lightbox.vo.DemoResetResponse;
import com.natsu.lightbox.vo.DemoSessionStatusResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoSessionControllerTest {

    @Mock
    private DemoSessionLifecycleService lifecycleService;

    @Mock
    private DemoSessionResetService resetService;

    @Mock
    private DemoAiQuotaService quotaService;

    @Test
    void endpointsShouldDelegateToLifecycleServices() {
        DemoSessionStatusResponse status = new DemoSessionStatusResponse(
                "session-1", "ACTIVE", LocalDateTime.now(), LocalDateTime.now().plusHours(1));
        DemoResetResponse reset = new DemoResetResponse(10L);
        DemoQuotaResponse quota = new DemoQuotaResponse(5, 1, 4, 100, 2, 98);
        when(lifecycleService.status()).thenReturn(status);
        when(lifecycleService.heartbeat()).thenReturn(status);
        when(resetService.reset()).thenReturn(reset);
        when(quotaService.status()).thenReturn(quota);
        DemoSessionController controller = new DemoSessionController(lifecycleService, resetService, quotaService);

        assertThat(controller.status().getData()).isSameAs(status);
        assertThat(controller.heartbeat().getData()).isSameAs(status);
        assertThat(controller.reset().getData()).isSameAs(reset);
        assertThat(controller.quota().getData()).isSameAs(quota);
        controller.close();

        verify(lifecycleService).close();
    }
}
