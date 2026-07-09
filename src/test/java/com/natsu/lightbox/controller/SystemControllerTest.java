package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.ApiResponse;
import com.natsu.lightbox.service.AiPipelineTaskRunner;
import com.natsu.lightbox.service.SystemHealthService;
import com.natsu.lightbox.vo.AiPipelineDeadLetterResponse;
import com.natsu.lightbox.vo.SystemHealthResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SystemControllerTest {

    @Mock
    private SystemHealthService systemHealthService;
    @Mock
    private AiPipelineTaskRunner aiPipelineTaskRunner;

    private SystemController systemController;

    @BeforeEach
    void setUp() {
        systemController = new SystemController(systemHealthService, aiPipelineTaskRunner);
    }

    @Test
    void pingShouldReturnOk() {
        ApiResponse<Map<String, String>> response = systemController.ping();

        assertThat(response.getData()).containsEntry("status", "ok");
    }

    @Test
    void healthShouldReturnSystemHealth() {
        SystemHealthResponse health = SystemHealthResponse.builder()
            .status("UP")
            .dependencies(List.of())
            .build();
        when(systemHealthService.check()).thenReturn(health);

        ApiResponse<SystemHealthResponse> response = systemController.health();

        assertThat(response.getData()).isSameAs(health);
    }

    @Test
    void aiPipelineDeadLettersShouldReturnRecentEntries() {
        List<AiPipelineDeadLetterResponse> entries = List.of(AiPipelineDeadLetterResponse.builder()
            .task("summary")
            .noteId(100L)
            .reason("failed")
            .build());
        when(aiPipelineTaskRunner.recentDeadLetters(10)).thenReturn(entries);

        ApiResponse<List<AiPipelineDeadLetterResponse>> response = systemController.aiPipelineDeadLetters(10);

        assertThat(response.getData()).isSameAs(entries);
    }
}
