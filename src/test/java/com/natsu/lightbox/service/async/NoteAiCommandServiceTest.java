package com.natsu.lightbox.service.async;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.ai.*;
import com.natsu.lightbox.service.demo.DemoAccessPolicy;
import org.junit.jupiter.api.Test;

class NoteAiCommandServiceTest {
    private final NoteMapper notes = mock(NoteMapper.class);
    private final AsyncTaskEnqueuer enqueuer = mock(AsyncTaskEnqueuer.class);
    private final AsyncTaskQueryService tasks = mock(AsyncTaskQueryService.class);
    private final DemoAccessPolicy policy = mock(DemoAccessPolicy.class);
    private final AiConfigService config = mock(AiConfigService.class);
    private final UserAiQuotaService quota = mock(UserAiQuotaService.class);
    private final NoteAiCommandService commands =
            new NoteAiCommandService(notes, enqueuer, tasks, policy, config, quota);

    @Test
    void foreignNoteMustNotConsumeQuotaOrStartGeneration() {
        var note = new NoteEntity();
        note.setUserId(2L);
        when(notes.selectById(10L)).thenReturn(note);
        try (var identity = mockStatic(SecurityUtils.class)) {
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
            assertThatThrownBy(() -> commands.regenerate(10L)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> commands.retry(10L, 20L)).isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(enqueuer, tasks, config, quota);
    }

    @Test
    void isolatedDemoMustNotStartBackgroundModelCalls() {
        when(policy.isIsolatedWorkspace()).thenReturn(true);
        assertThatThrownBy(() -> commands.regenerate(10L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(notes, enqueuer, tasks, config, quota);
    }

    @Test
    void manualGenerationChecksConfigurationAndQuotaBeforeEnqueue() {
        var note = new NoteEntity();
        note.setId(10L);
        note.setUserId(1L);
        when(notes.selectById(10L)).thenReturn(note);
        when(config.isAiEnabled()).thenReturn(true);
        try (var identity = mockStatic(SecurityUtils.class)) {
            identity.when(SecurityUtils::getCurrentUserId).thenReturn(1L);
            commands.regenerate(10L);
        }
        var order = inOrder(config, quota, enqueuer);
        order.verify(config).isAiEnabled();
        order.verify(quota).consume(1L);
        order.verify(enqueuer).enqueueSummaryNow(note);
    }
}
