package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.entity.AgentRunEventEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AgentRunServiceTest {

    private AgentRunMapper runMapper;
    private AgentRunEventMapper runEventMapper;
    private AgentConversationMapper conversationMapper;
    private ObjectMapper objectMapper;
    private AgentRunService runService;

    @BeforeEach
    void setUp() {
        initTableInfo(AgentRunEntity.class);
        initTableInfo(AgentRunEventEntity.class);
        runMapper = mock(AgentRunMapper.class);
        runEventMapper = mock(AgentRunEventMapper.class);
        conversationMapper = mock(AgentConversationMapper.class);
        objectMapper = new ObjectMapper();
        org.mockito.Mockito.doAnswer(call -> {
                    ((AgentRunEntity) call.getArgument(0)).setId(50L);
                    return 1;
                })
                .when(runMapper)
                .insert(any(AgentRunEntity.class));
        runService = new AgentRunService(
                runMapper,
                runEventMapper,
                conversationMapper,
                objectMapper,
                new com.natsu.lightbox.common.metrics.LightboxMetrics(null));
    }

    private void initTableInfo(Class<?> entityType) {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace(entityType.getName());
        TableInfoHelper.initTableInfo(assistant, entityType);
    }

    @Test
    void losingTerminalTransitionMustNotReleaseLockOrRecordCompletion() {
        var metrics = mock(com.natsu.lightbox.common.metrics.LightboxMetrics.class);
        var service = new AgentRunService(runMapper, runEventMapper, conversationMapper, objectMapper, metrics);
        var run = new AgentRunEntity();
        run.setId(50L);
        run.setConversationId(10L);
        run.setStatus("SUCCEEDED");
        when(runMapper.selectById(50L)).thenReturn(run);
        service.transitionStatus(50L, "SUCCEEDED", null);
        org.mockito.Mockito.verifyNoInteractions(metrics, conversationMapper);
    }

    @Test
    void createAndAcquireRunShouldSucceedWhenConversationIsAvailable() {
        when(conversationMapper.acquireActiveRun(eq(10L), eq(1L), any())).thenReturn(1);

        AgentRunEntity run = runService.createAndAcquireRun(1L, 10L, "CHAT", "hello", 100L);

        assertThat(run.getStatus()).isEqualTo(AgentRunService.STATUS_RUNNING);
        verify(runMapper).insert(any(AgentRunEntity.class));
        verify(conversationMapper).acquireActiveRun(eq(10L), eq(1L), any());
    }

    @Test
    void createAndAcquireRunShouldFailWhenLockCannotBeAcquired() {
        when(conversationMapper.acquireActiveRun(eq(10L), eq(1L), any())).thenReturn(0);

        assertThatThrownBy(() -> runService.createAndAcquireRun(1L, 10L, "CHAT", "hello", 100L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("already generating");

        ArgumentCaptor<AgentRunEntity> captor = ArgumentCaptor.forClass(AgentRunEntity.class);
        verify(runMapper).updateById(captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo(AgentRunService.STATUS_FAILED);
    }

    @Test
    void recordEventShouldAssignMonotonicSequenceAndPersist() {
        when(runEventMapper.selectMaxSeqByRunId(50L)).thenReturn(0L);

        AgentEvent event1 = runService.recordEvent(50L, AgentEvent.thinking("Thinking step 1"));
        AgentEvent event2 = runService.recordEvent(50L, AgentEvent.thinking("Thinking step 2"));

        assertThat(event1.seq()).isEqualTo(1L);
        assertThat(event1.runId()).isEqualTo(50L);
        assertThat(event2.seq()).isEqualTo(2L);
        assertThat(event2.runId()).isEqualTo(50L);

        ArgumentCaptor<AgentRunEventEntity> entityCaptor = ArgumentCaptor.forClass(AgentRunEventEntity.class);
        verify(runEventMapper, org.mockito.Mockito.times(2)).insert(entityCaptor.capture());
        List<AgentRunEventEntity> inserted = entityCaptor.getAllValues();
        assertThat(inserted.get(0).getSeq()).isEqualTo(1L);
        assertThat(inserted.get(1).getSeq()).isEqualTo(2L);
    }

    @Test
    void transitionStatusShouldReleaseLockOnTerminalStatus() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(50L);
        run.setConversationId(10L);
        run.setStatus(AgentRunService.STATUS_RUNNING);
        when(runMapper.selectById(50L)).thenReturn(run);

        when(runMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);
        runService.transitionStatus(50L, AgentRunService.STATUS_SUCCEEDED, null);

        verify(conversationMapper).releaseActiveRun(10L, 50L);
        verify(runMapper).update(eq(null), any(Wrapper.class));
    }

    @Test
    void getRunShouldValidateUserOwnership() {
        AgentRunEntity run = new AgentRunEntity();
        run.setId(50L);
        run.setUserId(2L);
        when(runMapper.selectById(50L)).thenReturn(run);

        assertThatThrownBy(() -> runService.getRun(1L, 50L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void recoverInterruptedRunsShouldMarkUnfinishedRunsAsFailedAndClearActiveRuns() {
        runService.recoverInterruptedRuns();

        verify(runMapper).update(eq(null), any(Wrapper.class));
        verify(conversationMapper).clearAllActiveRuns();
    }
}
