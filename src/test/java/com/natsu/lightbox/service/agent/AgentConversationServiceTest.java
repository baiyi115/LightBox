package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentMessageEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentMessageMapper;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import com.natsu.lightbox.service.ai.AiProperties;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AgentConversationServiceTest {

    private AgentConversationMapper conversationMapper;
    private AgentMessageMapper messageMapper;
    private AgentPendingActionMapper pendingActionMapper;
    private AgentRunMapper runMapper;
    private AgentRunEventMapper runEventMapper;
    private AgentConversationService service;
    private AiProperties aiProperties;

    @BeforeEach
    void setUp() {
        initTableInfo(AgentConversationEntity.class);
        initTableInfo(AgentMessageEntity.class);
        initTableInfo(com.natsu.lightbox.entity.AgentPendingActionEntity.class);
        initTableInfo(com.natsu.lightbox.entity.AgentRunEntity.class);
        conversationMapper = mock(AgentConversationMapper.class);
        messageMapper = mock(AgentMessageMapper.class);
        pendingActionMapper = mock(AgentPendingActionMapper.class);
        runMapper = mock(AgentRunMapper.class);
        runEventMapper = mock(AgentRunEventMapper.class);
        aiProperties = new AiProperties();
        service = new AgentConversationService(
                conversationMapper,
                messageMapper,
                pendingActionMapper,
                runMapper,
                runEventMapper,
                new ObjectMapper(),
                aiProperties);
    }

    private void initTableInfo(Class<?> entityType) {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace(entityType.getName());
        TableInfoHelper.initTableInfo(assistant, entityType);
    }

    @Test
    void createConversationShouldAssignUserAndDefaultTitle() {
        doAnswer(invocation -> {
                    AgentConversationEntity entity = invocation.getArgument(0);
                    entity.setId(10L);
                    return 1;
                })
                .when(conversationMapper)
                .insert(any(AgentConversationEntity.class));

        var response = service.createConversation(7L, "  ");

        assertThat(response.getId()).isEqualTo(10L);
        assertThat(response.getTitle()).isEqualTo("新对话");
        assertThat(response.getStatus()).isEqualTo(AgentConversationService.CONVERSATION_ACTIVE);
    }

    @Test
    void listMessagesShouldRejectConversationOwnedByAnotherUser() {
        when(conversationMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.listMessages(7L, 99L, 1, 50))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Agent conversation not found");

        verify(messageMapper, times(0)).selectPage(any(), any());
    }

    @Test
    void deleteConversationShouldRemoveActionsEventsRunsAndMessages() {
        when(conversationMapper.lockOwnedConversation(10L, 7L)).thenReturn(conversation(10L, 7L));

        service.deleteConversation(7L, 10L);

        verify(pendingActionMapper).delete(any());
        verify(runEventMapper).deleteByConversation(10L, 7L);
        verify(runMapper).delete(any());
        verify(messageMapper).delete(any());
        verify(conversationMapper).delete(any());
    }

    @Test
    void deleteConversationShouldRefuseAnActiveRun() {
        AgentConversationEntity conversation = conversation(10L, 7L);
        conversation.setActiveRunId(99L);
        when(conversationMapper.lockOwnedConversation(10L, 7L)).thenReturn(conversation);

        assertThatThrownBy(() -> service.deleteConversation(7L, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Wait for the current response");

        verify(pendingActionMapper, never()).delete(any());
        verify(conversationMapper, never()).delete(any());
    }

    @Test
    void deleteConversationShouldNotRemoveAnotherUsersData() {
        assertThatThrownBy(() -> service.deleteConversation(7L, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Agent conversation not found");

        verify(runEventMapper, never()).deleteByConversation(any(), any());
        verify(conversationMapper, never()).delete(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void loadModelContextShouldReturnChronologicalUserAndAssistantMessages() {
        AgentConversationEntity conversation = conversation(10L, 7L);
        when(conversationMapper.selectOne(any())).thenReturn(conversation);
        AgentMessageEntity assistant = message(3L, "assistant", "answer");
        AgentMessageEntity user = message(2L, "user", "question");
        when(messageMapper.selectList(any())).thenReturn(List.of(assistant, user));

        List<AgentMessage> context = service.loadModelContext(7L, 10L);

        assertThat(context).extracting(AgentMessage::getRole).containsExactly("user", "assistant");
        assertThat(context).extracting(AgentMessage::getContent).containsExactly("question", "answer");
        verify(messageMapper).selectList(any(Wrapper.class));
    }

    @Test
    void loadModelContextShouldDropOldMessagesWhenTokenBudgetIsExceeded() {
        aiProperties.getContext().setMaxHistoryTokens(256);
        when(conversationMapper.selectOne(any())).thenReturn(conversation(10L, 7L));
        AgentMessageEntity newest = message(3L, "assistant", "最新回答");
        AgentMessageEntity recent = message(2L, "user", "最近问题");
        AgentMessageEntity old = message(1L, "assistant", "旧".repeat(400));
        when(messageMapper.selectList(any())).thenReturn(List.of(newest, recent, old));

        List<AgentMessage> context = service.loadModelContext(7L, 10L);

        assertThat(context).extracting(AgentMessage::getContent).containsExactly("最近问题", "最新回答");
    }

    @Test
    void beginTurnShouldInsertOnlyUserAndGeneratingAssistantMessages() {
        AgentConversationEntity conversation = conversation(10L, 7L);
        conversation.setTitle("新对话");
        when(conversationMapper.selectOne(any())).thenReturn(conversation);
        AtomicLong id = new AtomicLong(100);
        doAnswer(invocation -> {
                    AgentMessageEntity entity = invocation.getArgument(0);
                    entity.setId(id.incrementAndGet());
                    return 1;
                })
                .when(messageMapper)
                .insert(any(AgentMessageEntity.class));

        AgentConversationService.AgentTurn turn = service.beginTurn(7L, 10L, "Summarize my notes");

        assertThat(turn.userMessageId()).isEqualTo(101L);
        assertThat(turn.assistantMessageId()).isEqualTo(102L);
        verify(messageMapper, times(2)).insert(any(AgentMessageEntity.class));
        verify(conversationMapper).update(any(), any());
    }

    @Test
    void beginTurnInRetryModeShouldOnlyInsertAssistantMessage() {
        when(conversationMapper.selectOne(any())).thenReturn(conversation(10L, 7L));
        doAnswer(invocation -> {
                    AgentMessageEntity entity = invocation.getArgument(0);
                    entity.setId(120L);
                    return 1;
                })
                .when(messageMapper)
                .insert(any(AgentMessageEntity.class));

        AgentConversationService.AgentTurn turn = service.beginTurn(7L, 10L, "Summarize my notes", true);

        // Regenerating must not store the same question twice.
        assertThat(turn.userMessageId()).isNull();
        assertThat(turn.assistantMessageId()).isEqualTo(120L);
        verify(messageMapper, times(1)).insert(any(AgentMessageEntity.class));
        verify(conversationMapper).update(any(), any());
    }

    @Test
    void prepareRetryShouldDeleteTrailingAssistantMessage() {
        when(conversationMapper.selectOne(any())).thenReturn(conversation(10L, 7L));
        when(messageMapper.selectOne(any())).thenReturn(message(9L, "assistant", "old answer"));

        service.prepareRetry(7L, 10L, null);

        verify(messageMapper).deleteById(9L);
    }

    @Test
    void prepareRetryShouldRefuseConversationOfAnotherUser() {
        when(conversationMapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.prepareRetry(7L, 10L, 9L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Agent conversation not found");

        verify(messageMapper, times(0)).deleteById(any(Long.class));
    }

    @Test
    void completeAssistantShouldUseSingleUpdate() {
        service.completeAssistant(102L, "done", "{\"references\":[]}");

        verify(messageMapper).update(any(), any());
    }

    @Test
    void recoverInterruptedMessagesShouldMarkGeneratingRowsFailed() {
        service.recoverInterruptedMessages();

        verify(messageMapper).update(any(), any());
    }

    @Test
    void resolveActionShouldPersistResolvedStatus() throws Exception {
        when(conversationMapper.selectOne(any())).thenReturn(conversation(10L, 7L));
        AgentMessageEntity assistant = message(102L, "assistant", "确认创建？");
        assistant.setMetadataJson("{\"actions\":[{\"actionId\":\"action-1\",\"status\":\"pending\"}]}");
        when(messageMapper.selectOne(any())).thenReturn(assistant);

        service.resolveAction(7L, 10L, 102L, "action-1", "approved");

        verify(messageMapper).update(any(), any());
    }

    private AgentConversationEntity conversation(Long id, Long userId) {
        AgentConversationEntity entity = new AgentConversationEntity();
        entity.setId(id);
        entity.setUserId(userId);
        entity.setTitle("Conversation");
        entity.setStatus(AgentConversationService.CONVERSATION_ACTIVE);
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        return entity;
    }

    private AgentMessageEntity message(Long id, String role, String content) {
        AgentMessageEntity entity = new AgentMessageEntity();
        entity.setId(id);
        entity.setConversationId(10L);
        entity.setRole(role);
        entity.setContent(content);
        entity.setStatus(AgentConversationService.MESSAGE_COMPLETED);
        return entity;
    }
}
