package com.natsu.lightbox.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.mapper.AgentConversationMapper;
import com.natsu.lightbox.mapper.AgentPendingActionMapper;
import com.natsu.lightbox.mapper.AgentRunEventMapper;
import com.natsu.lightbox.mapper.AgentRunMapper;
import com.natsu.lightbox.service.agent.AgentEvent;
import com.natsu.lightbox.service.agent.AgentPendingAction;
import com.natsu.lightbox.service.agent.AgentRecoveryService;
import com.natsu.lightbox.service.agent.AgentRunEventWriter;
import com.natsu.lightbox.service.agent.AgentRunService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Same real SQL/transaction contract exercised by Docker and opt-in isolated local MySQL. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AgentRunEventDatabaseContract {
    protected abstract String jdbcUrl();

    protected abstract String username();

    protected abstract String password();

    private DataSource dataSource;
    private JdbcTemplate jdbc;
    private AgentRunMapper runs;
    private AgentRunEventMapper events;
    private AgentConversationMapper conversations;
    private AgentPendingActionMapper actions;
    private ObjectMapper objectMapper;
    private AgentRunEventWriter writer;
    private AgentRunService service;
    private AgentRecoveryService recovery;
    private TransactionTemplate tx;
    private long userId;
    private long conversationId;
    private long runId;

    @BeforeAll
    void configureRealDatabase() throws Exception {
        // Never allow the opt-in path to migrate a normal app/user database.
        assertThat(jdbcUrl()).matches("jdbc:mysql://[^/]+/lightbox_l2_test[^?]*(\\?.*)?");
        dataSource = new DriverManagerDataSource(jdbcUrl(), username(), password());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(dataSource);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AgentRunMapper.class);
        configuration.addMapper(AgentRunEventMapper.class);
        configuration.addMapper(AgentConversationMapper.class);
        configuration.addMapper(AgentPendingActionMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        SqlSessionTemplate session = new SqlSessionTemplate(factory.getObject());
        runs = session.getMapper(AgentRunMapper.class);
        events = session.getMapper(AgentRunEventMapper.class);
        conversations = session.getMapper(AgentConversationMapper.class);
        actions = session.getMapper(AgentPendingActionMapper.class);
        objectMapper = new ObjectMapper();
        var manager = new DataSourceTransactionManager(dataSource);
        tx = new TransactionTemplate(manager);
        writer = new AgentRunEventWriter(runs, events, objectMapper, manager);
        service = new AgentRunService(runs, events, conversations, writer, new LightboxMetrics(null));
        recovery = new AgentRecoveryService(conversations, runs, events, actions, objectMapper);
    }

    @BeforeEach
    void fixture() {
        String name = "l2-" + UUID.randomUUID().toString().substring(0, 20);
        jdbc.update(
                "INSERT INTO `user` (username, password, email) VALUES (?, 'not-a-login', ?)",
                name,
                name + "@test.invalid");
        userId = jdbc.queryForObject("SELECT id FROM `user` WHERE username = ?", Long.class, name);
        var conversation = new AgentConversationEntity();
        conversation.setUserId(userId);
        conversation.setTitle("L2 fixture");
        conversation.setStatus("active");
        conversations.insert(conversation);
        conversationId = conversation.getId();
        runId = tx.execute(status -> service.createAndAcquireRun(userId, conversationId, "CHAT", "fixture", null)
                .getId());
    }

    @Test
    void concurrentWritersAllocateContiguousCommittedSequencesAndPublishVisibleRows() throws Exception {
        var pool = Executors.newFixedThreadPool(6);
        var gate = new CountDownLatch(1);
        List<AgentEvent> published = new CopyOnWriteArrayList<>();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 24; i++) {
                futures.add(pool.submit(() -> {
                    gate.await();
                    writer.publish(runId, AgentEvent.thinking("concurrent"), event -> {
                        // A separate JDBC connection must already see the row.
                        assertThat(jdbc.queryForObject(
                                        "SELECT COUNT(*) FROM agent_run_event WHERE run_id=? AND seq=?",
                                        Long.class,
                                        runId,
                                        event.seq()))
                                .isEqualTo(1);
                        published.add(event);
                    });
                    return null;
                }));
            }
            gate.countDown();
            for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForList("SELECT seq FROM agent_run_event WHERE run_id=? ORDER BY seq", Long.class, runId))
                .containsExactlyElementsOf(
                        java.util.stream.LongStream.rangeClosed(1, 24).boxed().toList());
        assertThat(published).hasSize(24);
        assertThat(events.selectMaxSeqByRunId(runId)).isEqualTo(24);
    }

    @Test
    void httpRecoveryUsesAuthenticatedIdentityAndNeverMutatesExecution() throws Exception {
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(
                        new com.natsu.lightbox.controller.AgentRecoveryController(recovery, service))
                .setControllerAdvice(new com.natsu.lightbox.common.exception.GlobalExceptionHandler())
                .build();
        var user = new com.natsu.lightbox.entity.UserEntity();
        user.setId(userId);
        user.setUsername("fixture");
        user.setPassword("not-a-login");
        var login = new com.natsu.lightbox.security.LoginUser(user);
        try {
            org.springframework.security.core.context.SecurityContextHolder.getContext()
                    .setAuthentication(
                            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                                    login, null, login.getAuthorities()));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                            "/api/agent/conversations/{id}/recovery", conversationId))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                            .isOk())
                    .andExpect(
                            org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.run.id")
                                    .value(runId));
            user.setId(userId + 100000);
            var other = new com.natsu.lightbox.security.LoginUser(user);
            org.springframework.security.core.context.SecurityContextHolder.getContext()
                    .setAuthentication(
                            new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                                    other, null, other.getAuthorities()));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                            "/api/agent/conversations/{id}/recovery", conversationId))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                            .isNotFound());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                            "/api/agent/runs/{id}/event-page", runId))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status()
                            .isNotFound());
            assertThat(runs.selectById(runId).getStatus()).isEqualTo("RUNNING");
            assertThat(events.selectMaxSeqByRunId(runId)).isZero();
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void retentionNeverReusesCommittedCursor() {
        writer.publish(runId, AgentEvent.thinking("before retention"), event -> assertThat(event.seq())
                .isEqualTo(1));
        jdbc.update("UPDATE agent_run SET events_complete=FALSE WHERE id=?", runId);
        jdbc.update("DELETE FROM agent_run_event WHERE run_id=?", runId);
        writer.publish(runId, AgentEvent.thinking("after retention"), event -> assertThat(event.seq())
                .isEqualTo(2));
        assertThat(runs.selectById(runId).getLastEventSeq()).isEqualTo(2);
        assertThat(events.selectMaxSeqByRunId(runId)).isEqualTo(2);
    }

    @Test
    void outerTransactionPublishesOnlyAfterCommitAndNeverOnRollback() {
        List<AgentEvent> published = new ArrayList<>();
        tx.executeWithoutResult(status -> {
            writer.publish(runId, AgentEvent.thinking("commit"), published::add);
            assertThat(published).isEmpty();
            assertThat(independentlyCommittedCount()).isZero();
        });
        assertThat(published).hasSize(1);
        tx.executeWithoutResult(status -> {
            writer.publish(runId, AgentEvent.thinking("rollback"), published::add);
            status.setRollbackOnly();
        });
        assertThat(published).hasSize(1);
        assertThat(events.selectMaxSeqByRunId(runId)).isEqualTo(1);
        assertThat(runs.selectById(runId).getEventsComplete()).isFalse();
        writer.publish(runId, AgentEvent.thinking("after rollback"), published::add);
        assertThat(published.get(1).seq()).isEqualTo(2);
    }

    @Test
    void staleOuterSnapshotStillAllocatesFromNewestCommittedSequence() throws Exception {
        tx.executeWithoutResult(status -> {
            assertThat(events.selectMaxSeqByRunId(runId)).isZero(); // establish repeatable-read snapshot
            var pool = Executors.newSingleThreadExecutor();
            try {
                pool.submit(() -> writer.publish(runId, AgentEvent.thinking("other transaction"), event -> {}))
                        .get(10, TimeUnit.SECONDS);
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            } finally {
                pool.shutdownNow();
            }
            writer.publish(runId, AgentEvent.thinking("stale outer snapshot"), event -> assertThat(event.seq())
                    .isEqualTo(2));
        });
        assertThat(events.selectMaxSeqByRunId(runId)).isEqualTo(2);
    }

    @Test
    void failedInsertMarksHistoryIncompleteWithoutInventingSequence() {
        List<AgentEvent> published = new ArrayList<>();
        assertThatThrownBy(() -> writer.publish(
                        runId, new AgentEvent("x".repeat(128), null, null, "too long type"), published::add))
                .isInstanceOf(RuntimeException.class);
        assertThat(published).isEmpty();
        assertThat(events.selectMaxSeqByRunId(runId)).isZero();
        assertThat(runs.selectById(runId).getEventsComplete()).isFalse();
        writer.publish(runId, AgentEvent.thinking("first real event"), published::add);
        assertThat(published.get(0).seq()).isEqualTo(1);
    }

    @Test
    void failedOuterInsertIsMarkedAfterCallerRollback() {
        List<AgentEvent> published = new ArrayList<>();
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> writer.publish(
                        runId, new AgentEvent("x".repeat(128), null, null, "too long type"), published::add)))
                .isInstanceOf(RuntimeException.class);
        assertThat(published).isEmpty();
        assertThat(events.selectMaxSeqByRunId(runId)).isZero();
        assertThat(runs.selectById(runId).getEventsComplete()).isFalse();
    }

    @Test
    void subscriberFailureDoesNotInvalidateCommittedHistory() {
        assertThatThrownBy(() -> writer.publish(runId, AgentEvent.thinking("committed"), event -> {
                    throw new IllegalStateException("disconnected");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(events.selectMaxSeqByRunId(runId)).isEqualTo(1);
        assertThat(runs.selectById(runId).getEventsComplete()).isTrue();
    }

    @Test
    void pagedReplayHonorsSnapshotHorizonAndLegacyEndpointIsBounded() {
        for (int i = 0; i < 205; i++) writer.publish(runId, AgentEvent.thinking("page"), event -> {});
        var first = tx.execute(status -> service.getEventPage(userId, runId, 0L, 100, 201L));
        assertThat(first.events()).hasSize(100);
        assertThat(first.nextSeq()).isEqualTo(100);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.highWatermark()).isEqualTo(201);
        var second = service.getEventPage(userId, runId, first.nextSeq(), 100, first.highWatermark());
        var last = service.getEventPage(userId, runId, second.nextSeq(), 100, first.highWatermark());
        assertThat(last.events()).hasSize(1);
        assertThat(last.nextSeq()).isEqualTo(201);
        assertThat(last.hasMore()).isFalse();
        assertThat(service.getEventsAfter(userId, runId, 0L)).hasSize(200);
        assertThat(service.getEventPage(userId, runId, 201L, 100, 201L).events())
                .isEmpty();
        assertThat(service.getEventPage(userId, runId, 999L, 100, 201L).nextSeq())
                .isEqualTo(999);
        assertThat(service.getEventPage(userId, runId, 0L, 100, 0L).events()).isEmpty();
    }

    @Test
    void recoveryIncludesTerminalRunAuthoritativeMessageAndOnlyCurrentPendingActions() throws Exception {
        jdbc.update(
                "INSERT INTO agent_message (conversation_id, role, content, status) VALUES (?, 'assistant', 'done', 'completed')",
                conversationId);
        long assistantId = jdbc.queryForObject(
                "SELECT MAX(id) FROM agent_message WHERE conversation_id=?", Long.class, conversationId);
        service.linkAssistant(runId, assistantId);
        writer.publish(runId, AgentEvent.answer("done"), event -> {});
        service.transitionStatus(runId, AgentRunService.STATUS_WAITING_APPROVAL, null);
        insertAction("PENDING", true);
        insertAction("APPROVED", true);
        insertAction("REJECTED", true);
        insertAction("CLAIMED", true);
        insertAction("PENDING", false);
        var snapshot = tx.execute(status -> recovery.getRecovery(userId, conversationId));
        assertThat(snapshot.run().getAssistantMessageId()).isEqualTo(assistantId);
        assertThat(snapshot.highWatermark()).isEqualTo(1);
        assertThat(snapshot.pendingActions()).hasSize(1);
        assertThat(snapshot.pendingActions().get(0).getStatus()).isEqualTo("pending");
        service.transitionStatus(runId, AgentRunService.STATUS_SUCCEEDED, null);
        assertThat(conversations.selectById(conversationId).getActiveRunId()).isNull();
        assertThat(recovery.getRecovery(userId, conversationId).run().getStatus())
                .isEqualTo("SUCCEEDED");
    }

    @Test
    void ownershipIsCheckedEvenForConversationWithNoRuns() {
        long other = userId + 100000;
        assertThatThrownBy(() -> recovery.getRecovery(other, conversationId)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.getEventPage(other, runId, 0L, 100, null))
                .isInstanceOf(BusinessException.class);
        var empty = new AgentConversationEntity();
        empty.setUserId(userId);
        empty.setTitle("empty");
        empty.setStatus("active");
        conversations.insert(empty);
        assertThat(recovery.getRecovery(userId, empty.getId()).run()).isNull();
        assertThatThrownBy(() -> recovery.getRecovery(other, empty.getId())).isInstanceOf(BusinessException.class);
    }

    @Test
    void migrationDefaultsLegacyHistoryToIncompleteAndRestartKeepsApprovalState() {
        jdbc.update(
                "INSERT INTO agent_run (conversation_id,user_id,status) VALUES (?,?,'WAITING_APPROVAL')",
                conversationId,
                userId);
        long waiting = jdbc.queryForObject(
                "SELECT MAX(id) FROM agent_run WHERE conversation_id=?", Long.class, conversationId);
        assertThat(runs.selectById(waiting).getEventsComplete()).isFalse();
        jdbc.update(
                "INSERT INTO agent_message (conversation_id,role,content,status) VALUES (?,'assistant','','generating')",
                conversationId);
        long assistant = jdbc.queryForObject(
                "SELECT MAX(id) FROM agent_message WHERE conversation_id=?", Long.class, conversationId);
        service.linkAssistant(runId, assistant);
        tx.executeWithoutResult(status -> service.recoverInterruptedRuns());
        assertThat(runs.selectById(runId).getStatus()).isEqualTo("FAILED");
        assertThat(runs.selectById(waiting).getStatus()).isEqualTo("WAITING_APPROVAL");
        assertThat(jdbc.queryForObject("SELECT status FROM agent_message WHERE id=?", String.class, assistant))
                .isEqualTo("failed");
    }

    private long independentlyCommittedCount() {
        try (var connection = dataSource.getConnection();
                var query = connection.prepareStatement("SELECT COUNT(*) FROM agent_run_event WHERE run_id=?")) {
            query.setLong(1, runId);
            try (var result = query.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        } catch (java.sql.SQLException ex) {
            throw new RuntimeException(ex);
        }
    }

    private void insertAction(String status, boolean future) throws Exception {
        var action = new AgentPendingAction();
        action.setActionId(UUID.randomUUID().toString());
        action.setUserId(userId);
        action.setConversationId(conversationId);
        action.setRunId(runId);
        action.setType("create_note");
        jdbc.update(
                "INSERT INTO agent_pending_action (action_id,user_id,conversation_id,run_id,action_type,payload_json,status,expires_at) "
                        + "VALUES (?,?,?,?,?,?,?,?)",
                action.getActionId(),
                userId,
                conversationId,
                runId,
                action.getType(),
                objectMapper.writeValueAsString(action),
                status,
                java.time.LocalDateTime.now().plusMinutes(future ? 10 : -10));
    }
}
