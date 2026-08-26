package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class AgentPendingActionServiceTest {

    private AgentPendingActionMapper pendingActionMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private ObjectMapper objectMapper;
    private AgentConversationService conversationService;
    private AgentRunService agentRunService;
    private AgentPendingActionService pendingActionService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        initTableInfo(AgentPendingActionEntity.class);
        pendingActionMapper = mock(AgentPendingActionMapper.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        objectMapper = new ObjectMapper();
        conversationService = mock(AgentConversationService.class);
        agentRunService = mock(AgentRunService.class);
        pendingActionService = new AgentPendingActionService(
            pendingActionMapper, redisTemplate, objectMapper, conversationService, agentRunService);
    }

    private void initTableInfo(Class<?> entityType) {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace(entityType.getName());
        TableInfoHelper.initTableInfo(assistant, entityType);
    }

    @Test
    void saveShouldPersistEntityAndStoreInRedis() throws Exception {
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId("action-1")
            .userId(1L)
            .conversationId(10L)
            .runId(50L)
            .type("create_note")
            .title("New Note")
            .contentMd("Content")
            .build();

        pendingActionService.save(action);

        verify(pendingActionMapper).insert(any(AgentPendingActionEntity.class));
        verify(valueOperations).set(eq("agent:action:1:action-1"), any(String.class), eq(Duration.ofMinutes(10)));
    }

    @Test
    void claimShouldReturnActionFromRedisAndMarkClaimedInDb() throws Exception {
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId("action-1")
            .userId(1L)
            .type("create_note")
            .title("New Note")
            .build();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-1"))))
            .thenReturn(objectMapper.writeValueAsString(action));

        AgentPendingAction claimed = pendingActionService.claim(1L, "action-1");

        assertThat(claimed).isNotNull();
        assertThat(claimed.getActionId()).isEqualTo("action-1");
        verify(pendingActionMapper).update(eq(null), any(Wrapper.class));
    }

    @Test
    void claimShouldFallbackToDatabaseWhenRedisReturnsNull() throws Exception {
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId("action-fallback")
            .userId(1L)
            .type("create_note")
            .title("Fallback Note")
            .build();
        AgentPendingActionEntity entity = new AgentPendingActionEntity();
        entity.setId(99L);
        entity.setActionId("action-fallback");
        entity.setUserId(1L);
        entity.setStatus(AgentPendingActionService.STATUS_PENDING);
        entity.setPayloadJson(objectMapper.writeValueAsString(action));
        entity.setExpiresAt(LocalDateTime.now().plusHours(1));

        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-fallback"))))
            .thenReturn(null);
        when(pendingActionMapper.selectOne(any(Wrapper.class))).thenReturn(entity);
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);

        AgentPendingAction claimed = pendingActionService.claim(1L, "action-fallback");

        assertThat(claimed).isNotNull();
        assertThat(claimed.getActionId()).isEqualTo("action-fallback");
        assertThat(claimed.getTitle()).isEqualTo("Fallback Note");
    }

    @Test
    void resolvePersistedShouldUpdateDbConversationAndRun() throws Exception {
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId("action-res")
            .userId(1L)
            .conversationId(10L)
            .assistantMessageId(102L)
            .runId(50L)
            .type("create_note")
            .build();

        pendingActionService.resolvePersisted(1L, action, "approved");

        verify(pendingActionMapper).update(eq(null), any(Wrapper.class));
        verify(conversationService).resolveAction(1L, 10L, 102L, "action-res", "approved");
        verify(agentRunService).transitionStatus(50L, AgentRunService.STATUS_SUCCEEDED, null);
    }

    @Test
    void expirePendingActionsShouldUpdateExpiredRows() throws Exception {
        pendingActionService.expirePendingActions();

        verify(pendingActionMapper).update(eq(null), any(Wrapper.class));
    }
}
