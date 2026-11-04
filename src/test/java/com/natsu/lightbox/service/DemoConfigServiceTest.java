package com.natsu.lightbox.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.DemoConfigUpdateRequest;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.service.demo.DemoConfigService;
import com.natsu.lightbox.vo.DemoConfigResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoConfigServiceTest {

    @Mock
    private DemoConfigMapper demoConfigMapper;

    private DemoConfigService demoConfigService;

    @BeforeEach
    void setUp() {
        demoConfigService = new DemoConfigService(demoConfigMapper, new ObjectMapper());
    }

    @Test
    void getConfigShouldDeserializePromptsAndCapabilities() {
        DemoConfigEntity entity = configEntity();
        when(demoConfigMapper.selectById(1L)).thenReturn(entity);

        DemoConfigResponse response = demoConfigService.getConfig();

        assertThat(response.suggestedPrompts()).containsExactly("Summarize this workspace");
        assertThat(response.capabilities()).containsEntry("NOTE_EDIT", true);
        assertThat(response.available()).isTrue();
    }

    @Test
    void updateShouldKeepTemplateAndPublishedReleasePointers() {
        DemoConfigEntity entity = configEntity();
        when(demoConfigMapper.selectById(1L)).thenReturn(entity);
        DemoConfigUpdateRequest request = new DemoConfigUpdateRequest(
                false,
                "Demo workspace",
                "Sessions are temporary",
                "welcome",
                List.of("Find deployment notes"),
                Map.of("NOTE_EDIT", true, "AGENT", false),
                60,
                10,
                5,
                50);

        DemoConfigResponse response = demoConfigService.update(request, 99L);

        ArgumentCaptor<DemoConfigEntity> captor = ArgumentCaptor.forClass(DemoConfigEntity.class);
        verify(demoConfigMapper).updateById(captor.capture());
        DemoConfigEntity updated = captor.getValue();
        assertThat(updated.getTemplateUserId()).isEqualTo(10L);
        assertThat(updated.getPublishedReleaseId()).isEqualTo(20L);
        assertThat(updated.getUpdatedBy()).isEqualTo(99L);
        assertThat(response.enabled()).isFalse();
        assertThat(response.available()).isFalse();
    }

    @Test
    void getConfigShouldNotExposeDemoAsAvailableWithoutPublishedRelease() {
        DemoConfigEntity entity = configEntity();
        entity.setPublishedReleaseId(null);
        when(demoConfigMapper.selectById(1L)).thenReturn(entity);

        DemoConfigResponse response = demoConfigService.getConfig();

        assertThat(response.enabled()).isTrue();
        assertThat(response.available()).isFalse();
    }

    private DemoConfigEntity configEntity() {
        DemoConfigEntity entity = new DemoConfigEntity();
        entity.setId(1L);
        entity.setEnabled(true);
        entity.setTemplateUserId(10L);
        entity.setPublishedReleaseId(20L);
        entity.setTitle("LightBox Demo");
        entity.setNotice("Temporary workspace");
        entity.setDefaultNoteKey("welcome");
        entity.setSuggestedPromptsJson("[\"Summarize this workspace\"]");
        entity.setCapabilitiesJson("{\"NOTE_EDIT\":true}");
        entity.setSessionTtlMinutes(120);
        entity.setMaxActiveSessions(20);
        entity.setSessionAiQuota(20);
        entity.setDailyAiQuota(200);
        return entity;
    }
}
