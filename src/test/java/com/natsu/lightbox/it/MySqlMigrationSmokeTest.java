package com.natsu.lightbox.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * The only place the SQL layer is exercised against a real MySQL: the production
 * V1 baseline and every later Flyway migration run in order. Unit tests mock
 * every mapper, so
 * migration syntax, the ngram FULLTEXT index, and the optimistic-lock CAS are
 * only verified here.
 *
 * <p>Skips automatically when no Docker daemon is available (e.g. plain unit runs).</p>
 */
@SpringBootTest(properties = "lightbox.async-task.enabled=false")
@org.springframework.test.context.ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class MySqlMigrationSmokeTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>(DockerImageName.parse("mysql:8.0.39")).withDatabaseName("lightbox");

    @Container
    @ServiceConnection
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @Autowired
    private NoteMapper noteMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void flywayShouldApplyAllMigrationsOntoTheSnapshotSchema() {
        Set<String> versions =
                new HashSet<>(jdbcTemplate.queryForList("SELECT version FROM flyway_schema_history", String.class));
        assertThat(versions)
                .contains("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17");

        Set<String> tables = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class));
        assertThat(tables)
                .contains(
                        "note",
                        "user",
                        "operation_log",
                        "site_config",
                        "demo_config",
                        "demo_release",
                        "demo_session",
                        "async_task",
                        "agent_run",
                        "agent_run_event",
                        "agent_pending_action",
                        "ai_config",
                        "auth_revocation",
                        "resource_manifest",
                        "note_link");

        Integer noteVersionColumns = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'note' AND column_name = 'version'",
                Integer.class);
        assertThat(noteVersionColumns).isEqualTo(1);

        Integer appearanceColumns = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = 'note' AND column_name IN ('icon', 'cover')",
                Integer.class);
        assertThat(appearanceColumns).isEqualTo(2);
    }

    @Test
    void v13FingerprintFormulasMatchTheJavaHashes() {
        // V13 rewrites summary fingerprints in SQL; both sides must hash the same bytes.
        String title = "拾光 LightBox", content = "第一行\n第二行 emoji 🎉";
        String oldJava = org.springframework.util.DigestUtils.md5DigestAsHex(
                (title + "\0" + content).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT MD5(CONCAT(?, CHAR(0 USING utf8mb4), ?))", String.class, title, content))
                .isEqualTo(oldJava);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT SHA2(CONCAT(?, CHAR(1 USING utf8mb4), ?), 256)", String.class, title, content))
                .isEqualTo(com.natsu.lightbox.common.ContentFingerprint.of(title, content));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM async_task WHERE task_type = 'AI_PIPELINE'", Long.class))
                .isZero();
    }

    @Test
    void ngramFulltextIndexShouldExistAndMatchChineseKeywords() {
        Integer indexColumns = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'note' AND index_name = 'ft_note_title_content'",
                Integer.class);
        assertThat(indexColumns).isEqualTo(2);

        long userId = 77001L;
        insertNote(userId, "部署检查清单", "上线前确认数据库迁移、回滚方案和监控告警。");
        insertNote(userId, "周末菜谱", "番茄炖牛腩需要小火慢炖两个小时。");

        List<NoteEntity> hits = noteMapper.searchByFulltext(userId, "部署", 10, 0);
        assertThat(hits).extracting(NoteEntity::getTitle).containsExactly("部署检查清单");
        assertThat(noteMapper.countByFulltext(userId, "部署")).isEqualTo(1);
    }

    @Test
    void optimisticLockCasShouldRejectStaleUpdate() {
        long userId = 77002L;
        NoteEntity note = insertNote(userId, "CAS note", "versioned content");

        NoteEntity firstReader = noteMapper.selectById(note.getId());
        NoteEntity staleReader = noteMapper.selectById(note.getId());

        firstReader.setTitle("updated by first");
        assertThat(noteMapper.updateById(firstReader)).isEqualTo(1);

        // The stale reader still carries the pre-update version, so its CAS must match zero rows.
        staleReader.setTitle("updated by stale");
        assertThat(noteMapper.updateById(staleReader)).isZero();
        assertThat(noteMapper.selectById(note.getId()).getTitle()).isEqualTo("updated by first");
    }

    @Autowired
    private com.natsu.lightbox.mapper.AuthRevocationMapper revocations;

    @Autowired
    private com.natsu.lightbox.mapper.AsyncTaskMapper tasks;

    @Autowired
    private com.natsu.lightbox.mapper.AgentPendingActionMapper actions;

    @Autowired
    private com.natsu.lightbox.mapper.AgentConversationMapper conversations;

    @Autowired
    private com.natsu.lightbox.mapper.ResourceManifestMapper manifestMapper;

    @Autowired
    private com.natsu.lightbox.service.storage.ResourceManifestStore manifests;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Autowired
    private com.natsu.lightbox.service.agent.AgentService agent;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.natsu.lightbox.service.agent.AgentPendingActionService pendingActions;

    @Test
    void durableRevocationUpsertNeverMovesBoundaryOrExpiryBackwards() {
        LocalDateTime expiry = LocalDateTime.now().plusHours(1);
        revocations.save("smoke-revocation", 1000L, expiry);
        revocations.save("smoke-revocation", 900L, expiry.minusMinutes(30));
        assertThat(revocations.find("smoke-revocation", expiry.minusMinutes(10)))
                .isEqualTo(1000L);
    }

    @Test
    void leaseAndMergeAreMutuallyExclusiveAndSkippedIsTerminal() {
        var task = com.natsu.lightbox.entity.AsyncTaskEntity.builder()
                .taskType("AI_SUMMARY")
                .aggregateType("NOTE")
                .aggregateId(999L)
                .userId(1L)
                .payloadJson("{}")
                .fingerprint("old")
                .status("PENDING")
                .attempts(0)
                .maxAttempts(3)
                .nextRunAt(LocalDateTime.now().minusMinutes(1))
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build();
        tasks.insert(task);
        LocalDateTime now = LocalDateTime.now();
        assertThat(tasks.acquireLease(task.getId(), "lease", now.plusSeconds(60), now))
                .isEqualTo(1);
        assertThat(tasks.mergePending(task.getId(), "{}", "new", now, now)).isZero();
        assertThat(tasks.selectById(task.getId()).getFingerprint()).isEqualTo("old");
        assertThat(tasks.markSkipped(task.getId(), "lease", "superseded", now)).isEqualTo(1);
        assertThat(tasks.acquireLease(task.getId(), "next", now.plusSeconds(60), now))
                .isZero();
    }

    @Test
    void stagedManifestSurvivesOuterRollbackWithoutActivatingOrLeavingCleanupTask() {
        var staged =
                new java.util.concurrent.atomic.AtomicReference<com.natsu.lightbox.entity.ResourceManifestEntity>();
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tx.execute(status -> {
                    var record = manifests.stage(77003L, List.of("note-images/77003/workspaces/test.png"));
                    staged.set(record);
                    manifests.activate(record);
                    manifests.queue(77003L, List.of("note-images/77003/old.png"));
                    throw new IllegalStateException("rollback");
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(manifestMapper.selectById(staged.get().getId()).getStatus()).isEqualTo("STAGING");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM async_task WHERE user_id=77003", Long.class))
                .isZero();
    }

    private void authenticate(long userId) {
        ensureUser(userId);
        var user = new com.natsu.lightbox.entity.UserEntity();
        user.setId(userId);
        user.setUsername("smoke-user-" + userId);
        var principal = new com.natsu.lightbox.security.LoginUser(user);
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        principal, null, principal.getAuthorities()));
    }

    private com.natsu.lightbox.service.agent.AgentPendingAction proposal(long user, String id) throws Exception {
        var conversation = new com.natsu.lightbox.entity.AgentConversationEntity();
        conversation.setUserId(user);
        conversation.setTitle("Approval smoke test");
        conversation.setStatus("active");
        conversation.setCreatedAt(LocalDateTime.now());
        conversation.setUpdatedAt(LocalDateTime.now());
        conversations.insert(conversation);
        var action = com.natsu.lightbox.service.agent.AgentPendingAction.builder()
                .actionId(id)
                .userId(user)
                .conversationId(conversation.getId())
                .type("create_note")
                .title("Approved once")
                .contentMd("body")
                .build();
        pendingActions.save(action);
        return action;
    }

    @Test
    void duplicateApprovalReturnsSameNoteWithoutRepeatingWrite() throws Exception {
        long user = 77004L;
        authenticate(user);
        try {
            proposal(user, "smoke-idempotent");
            var first = agent.approveAction(user, "smoke-idempotent");
            var second = agent.approveAction(user, "smoke-idempotent");
            assertThat(second.getNoteId()).isEqualTo(first.getNoteId());
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM note WHERE user_id=?", Long.class, user))
                    .isEqualTo(1);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void actionResolutionFailureRollsBackNoteAndClaimTogether() throws Exception {
        long user = 77005L;
        authenticate(user);
        try {
            proposal(user, "smoke-rollback");
            org.mockito.Mockito.doThrow(new IllegalStateException("resolution failure"))
                    .when(pendingActions)
                    .resolvePersisted(
                            org.mockito.ArgumentMatchers.eq(user),
                            org.mockito.ArgumentMatchers.any(),
                            org.mockito.ArgumentMatchers.eq("approved"));
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> agent.approveAction(user, "smoke-rollback"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM note WHERE user_id=?", Long.class, user))
                    .isZero();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT status FROM agent_pending_action WHERE action_id='smoke-rollback'", String.class))
                    .isEqualTo("PENDING");
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private NoteEntity insertNote(long userId, String title, String contentPlain) {
        ensureUser(userId);
        NoteEntity note = new NoteEntity();
        note.setUserId(userId);
        note.setTitle(title);
        note.setContentMd("# " + title);
        note.setContentPlain(contentPlain);
        note.setPinned(false);
        note.setSortOrder(0);
        note.setCreatedAt(LocalDateTime.now());
        note.setUpdatedAt(LocalDateTime.now());
        noteMapper.insert(note);
        return note;
    }

    private void ensureUser(long userId) {
        jdbcTemplate.update(
                "INSERT IGNORE INTO `user` (`id`, `username`, `password`, `email`) " + "VALUES (?, ?, 'smoke', ?)",
                userId,
                "smoke-user-" + userId,
                "smoke-" + userId + "@test.local");
    }
}
