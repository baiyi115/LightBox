package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.AgentPendingActionEntity;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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

        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);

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

        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);
        when(agentRunService.isWaitingApproval(50L)).thenReturn(true);
        pendingActionService.resolvePersisted(1L, action, "approved");

        verify(pendingActionMapper).update(eq(null), any(Wrapper.class));
        verify(conversationService).resolveAction(1L, 10L, 102L, "action-res", "approved");
        verify(agentRunService).transitionStatus(50L, AgentRunService.STATUS_SUCCEEDED, null);
    }

    @Test
    void resolvingOneOfSeveralActionsMustNotFinishRun() {
        var action = action("multi");
        action.setRunId(50L);
        when(agentRunService.isWaitingApproval(50L)).thenReturn(true);
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);
        when(pendingActionMapper.selectCount(any(Wrapper.class))).thenReturn(1L);
        pendingActionService.resolvePersisted(1L, action, "approved");
        verify(agentRunService, never()).transitionStatus(any(), any(), any());
    }

    @Test
    void resolvingWhileModelIsStreamingMustNotPrematurelyFinishRun() {
        var action = action("early");
        action.setRunId(50L);
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);
        pendingActionService.resolvePersisted(1L, action, "approved");
        verify(agentRunService, never()).transitionStatus(any(), any(), any());
    }

    @Test
    void approvedActionReturnsPersistedResultUnderRowLock() throws Exception {
        var action = action("done");
        action.setResultNoteId(99L);
        var row = new AgentPendingActionEntity();
        row.setStatus("APPROVED");
        row.setPayloadJson(objectMapper.writeValueAsString(action));
        when(pendingActionMapper.lockAction(1L, "done")).thenReturn(row);
        assertThat(pendingActionService.approvedResult(1L, "done").getNoteId()).isEqualTo(99L);
        verifyNoInteractions(conversationService, agentRunService);
    }

    @Test
    void expirePendingActionsShouldUpdateExpiredRows() throws Exception {
        pendingActionService.expirePendingActions();

        verify(pendingActionMapper).update(eq(null), any(Wrapper.class));
    }

    @Test
    void cachedActionMustNotBeReturnedWhenDatabaseClaimLosesRace() throws Exception {
        AgentPendingAction action = action("action-race");
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-race"))))
                .thenReturn(objectMapper.writeValueAsString(action));
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(0);

        assertThat(pendingActionService.claim(1L, "action-race")).isNull();
        verify(pendingActionMapper, never()).selectOne(any(Wrapper.class));
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void cachedClaimMustCheckOwnerPendingStatusAndCurrentExpiryInDatabase() throws Exception {
        AgentPendingAction action = action("action-expired");
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-expired"))))
                .thenReturn(objectMapper.writeValueAsString(action));
        LocalDateTime before = LocalDateTime.now();

        assertThat(pendingActionService.claim(1L, "action-expired")).isNull();

        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(pendingActionMapper).update(eq(null), captor.capture());
        LambdaUpdateWrapper<AgentPendingActionEntity> update = (LambdaUpdateWrapper) captor.getValue();
        assertThat(update.getSqlSegment()).contains("action_id =", "user_id =", "status =", "expires_at >");
        assertThat(update.getParamNameValuePairs().values())
                .contains("action-expired", 1L, AgentPendingActionService.STATUS_PENDING);
        assertThat(update.getParamNameValuePairs().values().stream()
                        .filter(LocalDateTime.class::isInstance)
                        .map(LocalDateTime.class::cast))
                .allMatch(time -> !time.isBefore(before));
    }

    @Test
    void foreignCachedPayloadMustNotAuthorizeAnAction() throws Exception {
        AgentPendingAction action = action("action-foreign");
        action.setUserId(2L);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-foreign"))))
                .thenReturn(objectMapper.writeValueAsString(action));

        assertThat(pendingActionService.claim(1L, "action-foreign")).isNull();
        verify(pendingActionMapper, never()).update(eq(null), any(Wrapper.class));
    }

    @Test
    void mismatchedCachedActionIdMustNotAuthorizeAnAction() throws Exception {
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:requested"))))
                .thenReturn(objectMapper.writeValueAsString(action("different-action")));

        assertThat(pendingActionService.claim(1L, "requested")).isNull();
        verify(pendingActionMapper, never()).update(eq(null), any(Wrapper.class));
    }

    @Test
    void corruptDatabasePayloadMustNotStrandClaimedAction() {
        AgentPendingActionEntity entity = new AgentPendingActionEntity();
        entity.setPayloadJson("invalid-json");
        when(pendingActionMapper.selectOne(any(Wrapper.class))).thenReturn(entity);

        assertThat(pendingActionService.claim(1L, "action-corrupt")).isNull();
        verify(pendingActionMapper, never()).update(eq(null), any(Wrapper.class));
    }

    @Test
    void databaseFallbackMustNotReturnActionWhenClaimLosesRace() throws Exception {
        AgentPendingActionEntity entity = entity(action("action-db-race"));
        when(pendingActionMapper.selectOne(any(Wrapper.class))).thenReturn(entity);
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(0);

        assertThat(pendingActionService.claim(1L, "action-db-race")).isNull();
    }

    @Test
    void redisReaderAndDatabaseFallbackMustShareOneClaim() throws Exception {
        AgentPendingAction action = action("action-concurrent");
        AtomicReference<String> cached = new AtomicReference<>(objectMapper.writeValueAsString(action));
        AtomicBoolean pending = new AtomicBoolean(true);
        CountDownLatch fallbackClaimed = new CountDownLatch(1);
        ThreadLocal<Boolean> cachedReader = ThreadLocal.withInitial(() -> false);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:action-concurrent"))))
                .thenAnswer(invocation -> {
                    String json = cached.getAndSet(null);
                    cachedReader.set(json != null);
                    return json;
                });
        when(pendingActionMapper.selectOne(any(Wrapper.class))).thenReturn(entity(action));
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenAnswer(invocation -> {
            if (cachedReader.get()) {
                if (!fallbackClaimed.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new AssertionError("Database fallback did not claim in time");
                }
                return pending.compareAndSet(true, false) ? 1 : 0;
            }
            int updated = pending.compareAndSet(true, false) ? 1 : 0;
            fallbackClaimed.countDown();
            return updated;
        });

        CompletableFuture<AgentPendingAction> first =
                CompletableFuture.supplyAsync(() -> pendingActionService.claim(1L, "action-concurrent"));
        CompletableFuture<AgentPendingAction> second =
                CompletableFuture.supplyAsync(() -> pendingActionService.claim(1L, "action-concurrent"));
        AgentPendingAction firstResult = first.get(5, java.util.concurrent.TimeUnit.SECONDS);
        AgentPendingAction secondResult = second.get(5, java.util.concurrent.TimeUnit.SECONDS);

        assertThat((firstResult != null ? 1 : 0) + (secondResult != null ? 1 : 0))
                .isEqualTo(1);
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void restoreMustNotReopenFinalizedOrExpiredAction() {
        pendingActionService.restore(action("action-finalized"));

        verifyNoInteractions(valueOperations);
        ArgumentCaptor<Wrapper> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(pendingActionMapper).update(eq(null), captor.capture());
        LambdaUpdateWrapper<AgentPendingActionEntity> update = (LambdaUpdateWrapper) captor.getValue();
        assertThat(update.getSqlSegment()).contains("user_id =", "status =", "expires_at >");
        assertThat(update.getParamNameValuePairs().values()).contains(1L, AgentPendingActionService.STATUS_CLAIMED);
    }

    @Test
    void restoreMustKeepOriginalDeadlineInsteadOfResettingTenMinutes() {
        AgentPendingAction action = action("action-restore");
        action.setExpiresAt(System.currentTimeMillis() + 30_000);
        when(pendingActionMapper.update(eq(null), any(Wrapper.class))).thenReturn(1);

        pendingActionService.restore(action);

        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).set(eq("agent:action:1:action-restore"), any(String.class), ttl.capture());
        assertThat(ttl.getValue()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void resolveMustNotUpdateConversationOrRunWhenClaimedTransitionFails() {
        AgentPendingAction action = action("action-resolve-race");
        action.setConversationId(10L);
        action.setAssistantMessageId(20L);
        action.setRunId(30L);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> pendingActionService.resolvePersisted(1L, action, "approved"))
                .isInstanceOf(com.natsu.lightbox.common.exception.BusinessException.class);

        verifyNoInteractions(conversationService, agentRunService);
    }

    @Test
    void saveMustPersistTheSameDefaultDeadlineInPayloadAndRow() throws Exception {
        AgentPendingAction action = action("action-default-expiry");
        pendingActionService.save(action);

        ArgumentCaptor<AgentPendingActionEntity> row = ArgumentCaptor.forClass(AgentPendingActionEntity.class);
        verify(pendingActionMapper).insert(row.capture());
        AgentPendingAction persisted =
                objectMapper.readValue(row.getValue().getPayloadJson(), AgentPendingAction.class);
        assertThat(persisted.getExpiresAt()).isNotNull().isEqualTo(action.getExpiresAt());
        assertThat(row.getValue()
                        .getExpiresAt()
                        .atZone(java.time.ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli())
                .isEqualTo(persisted.getExpiresAt());
    }

    private AgentPendingAction action(String actionId) {
        return AgentPendingAction.builder()
                .actionId(actionId)
                .userId(1L)
                .type("create_note")
                .build();
    }

    private AgentPendingActionEntity entity(AgentPendingAction action) throws Exception {
        AgentPendingActionEntity entity = new AgentPendingActionEntity();
        entity.setId(99L);
        entity.setActionId(action.getActionId());
        entity.setUserId(action.getUserId());
        entity.setStatus(AgentPendingActionService.STATUS_PENDING);
        entity.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        entity.setPayloadJson(objectMapper.writeValueAsString(action));
        return entity;
    }
}
