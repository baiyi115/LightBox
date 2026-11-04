package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.dto.SetupAdminRequest;
import com.natsu.lightbox.service.SetupService;
import com.natsu.lightbox.vo.SetupStatusResponse;
import com.natsu.lightbox.vo.UserProfileResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PublicSetupControllerTest {

    @Mock
    private SetupService setupService;

    @Test
    void statusReturnsNeedsSetup() {
        when(setupService.needsSetup()).thenReturn(true);
        SetupStatusResponse data = controller().status().getData();
        assertThat(data.needsSetup()).isTrue();
    }

    @Test
    void createAdminDelegatesToService() {
        SetupAdminRequest request = new SetupAdminRequest();
        request.setUsername("admin");
        request.setEmail("a@b.com");
        request.setPassword("password12345");
        UserProfileResponse profile = UserProfileResponse.builder()
                .id(1L)
                .username("admin")
                .email("a@b.com")
                .role("ADMIN")
                .build();
        when(setupService.initializeAdmin(request)).thenReturn(profile);

        assertThat(controller().createAdmin(request).getData()).isSameAs(profile);
        verify(setupService).initializeAdmin(request);
    }

    private PublicSetupController controller() {
        return new PublicSetupController(setupService);
    }
}
