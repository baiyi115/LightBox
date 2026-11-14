package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentRecoveryServiceTest {
    private final AgentConversationMapper conversations = mock(AgentConversationMapper.class);
    private final AgentRunMapper runs = mock(AgentRunMapper.class);
    private final AgentRunEventMapper events = mock(AgentRunEventMapper.class);
    private final AgentPendingActionMapper actions = mock(AgentPendingActionMapper.class);
    private final ObjectMapper json = new ObjectMapper();
    private final AgentRecoveryService service = new AgentRecoveryService(conversations, runs, events, actions, json);

    @BeforeEach
    void initializeMetadata() {
        for (Class<?> entity : List.of(AgentRunEntity.class, AgentPendingActionEntity.class)) {
            var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "recovery-test");
            assistant.setCurrentNamespace(entity.getName());
            TableInfoHelper.initTableInfo(assistant, entity);
        }
    }

    @Test
    void validatesConversationOwnershipBeforeAnyRunLookup() {
        assertThatThrownBy(() -> service.getRecovery(1L, 10L)).isInstanceOf(BusinessException.class);
        var foreign = new AgentConversationEntity();
        foreign.setUserId(2L);
        when(conversations.selectById(10L)).thenReturn(foreign);
        assertThatThrownBy(() -> service.getRecovery(1L, 10L)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(runs, events, actions);
    }

    @Test
    void ownedConversationWithoutRunsReturnsExplicitEmptySnapshot() {
        ownedConversation();
        var snapshot = service.getRecovery(1L, 10L);
        assertThat(snapshot.run()).isNull();
        assertThat(snapshot.highWatermark()).isZero();
        assertThat(snapshot.eventsComplete()).isFalse();
        assertThat(snapshot.pendingActions()).isEmpty();
        verifyNoInteractions(events, actions);
    }

    @Test
    void terminalSnapshotUsesDatabaseWatermarkAndRelationalDeadline() throws Exception {
        ownedConversation();
        var run = new AgentRunEntity();
        run.setId(50L);
        run.setUserId(1L);
        run.setConversationId(10L);
        run.setStatus("SUCCEEDED");
        run.setAssistantMessageId(102L);
        run.setEventsComplete(true);
        when(runs.selectOne(any(Wrapper.class))).thenReturn(run);
        when(events.selectMaxSeqByRunId(50L)).thenReturn(9L);
        var action = new AgentPendingAction();
        action.setActionId("action");
        action.setUserId(1L);
        action.setConversationId(10L);
        action.setRunId(50L);
        action.setExpiresAt(1L);
        var row = new AgentPendingActionEntity();
        row.setActionId("action");
        row.setPayloadJson(json.writeValueAsString(action));
        row.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        when(actions.selectList(any(Wrapper.class))).thenReturn(List.of(row));
        var snapshot = service.getRecovery(1L, 10L);
        assertThat(snapshot.run().getStatus()).isEqualTo("SUCCEEDED");
        assertThat(snapshot.run().getAssistantMessageId()).isEqualTo(102);
        assertThat(snapshot.highWatermark()).isEqualTo(9);
        assertThat(snapshot.eventsComplete()).isTrue();
        assertThat(snapshot.pendingActions()).hasSize(1);
        assertThat(snapshot.pendingActions().get(0).getExpiresAt()).isGreaterThan(System.currentTimeMillis());
    }

    private void ownedConversation() {
        var conversation = new AgentConversationEntity();
        conversation.setUserId(1L);
        when(conversations.selectById(10L)).thenReturn(conversation);
    }
}
