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
    private AgentRunEventWriter eventWriter;
    private AgentRunService runService;

    @BeforeEach
    void setUp() {
        initTableInfo(AgentRunEntity.class);
        initTableInfo(AgentRunEventEntity.class);
        runMapper = mock(AgentRunMapper.class);
        runEventMapper = mock(AgentRunEventMapper.class);
        conversationMapper = mock(AgentConversationMapper.class);
        eventWriter = mock(AgentRunEventWriter.class);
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
                eventWriter,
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
        var service = new AgentRunService(runMapper, runEventMapper, conversationMapper, eventWriter, metrics);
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
        assertThat(run.getEventsComplete()).isTrue();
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
    void durableEventsUseTransactionalWriterButDeltasNeverGetCursor() {
        java.util.List<AgentEvent> published = new java.util.ArrayList<>();
        var durable = AgentEvent.thinking("step");
        runService.publishEvent(50L, durable, published::add);
        verify(eventWriter).publish(eq(50L), eq(durable), any());
        runService.publishEvent(50L, AgentEvent.answerDelta("delta").withRunSeq(50L, 99L), published::add);
        assertThat(published).hasSize(1);
        assertThat(published.get(0).seq()).isNull();
        org.mockito.Mockito.verifyNoInteractions(runEventMapper);
    }

    @Test
    void eventPageValidatesCursorAndBounds() {
        assertThatThrownBy(() -> runService.getEventPage(1L, 50L, -1L, 100, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> runService.getEventPage(1L, 50L, 0L, 201, null))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> runService.getEventPage(1L, 50L, 0L, 0, null)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> runService.getEventPage(1L, 50L, 0L, 100, -1L)).isInstanceOf(BusinessException.class);
        org.mockito.Mockito.verifyNoInteractions(runMapper, runEventMapper);
    }

    @Test
    void eventPageUsesLimitPlusOneAndFixedHorizon() {
        var run = new AgentRunEntity();
        run.setId(50L);
        run.setUserId(1L);
        run.setConversationId(10L);
        run.setEventsComplete(true);
        var conversation = new com.natsu.lightbox.entity.AgentConversationEntity();
        conversation.setUserId(1L);
        when(runMapper.selectById(50L)).thenReturn(run);
        when(conversationMapper.selectById(10L)).thenReturn(conversation);
        when(runEventMapper.selectMaxSeqByRunId(50L)).thenReturn(5L);
        var first = new AgentRunEventEntity();
        first.setSeq(2L);
        var extra = new AgentRunEventEntity();
        extra.setSeq(3L);
        when(runEventMapper.selectList(any(Wrapper.class))).thenReturn(List.of(first, extra));
        var page = runService.getEventPage(1L, 50L, 1L, 1, 3L);
        assertThat(page.events()).hasSize(1);
        assertThat(page.nextSeq()).isEqualTo(2);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.highWatermark()).isEqualTo(3);
        assertThat(page.eventsComplete()).isTrue();
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(runEventMapper).selectList(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("LIMIT 2");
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
