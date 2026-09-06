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
import org.testcontainers.utility.MountableFile;

/**
 * The only place the SQL layer is exercised against a real MySQL: the production
 * init snapshot (sql/lightbox.sql) seeds the schema exactly like docker-compose
 * does, then Flyway applies V2~V7 on top. Unit tests mock every mapper, so
 * migration syntax, the ngram FULLTEXT index, and the optimistic-lock CAS are
 * only verified here.
 *
 * <p>Skips automatically when no Docker daemon is available (e.g. plain unit runs).</p>
 */
@SpringBootTest
@org.springframework.test.context.ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class MySqlMigrationSmokeTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>(DockerImageName.parse("mysql:8.0.39"))
        // sql/lightbox.sql creates and USEs schema `lightbox` itself; using the
        // same database name keeps the container identical to docker-compose.
        .withDatabaseName("lightbox")
        .withCopyFileToContainer(
            MountableFile.forHostPath("sql/lightbox.sql"),
            "/docker-entrypoint-initdb.d/01-lightbox.sql");

    @Container
    @ServiceConnection
    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
        .withExposedPorts(6379);

    @Autowired
    private NoteMapper noteMapper;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void flywayShouldApplyAllMigrationsOntoTheSnapshotSchema() {
        Set<String> versions = new HashSet<>(jdbcTemplate.queryForList(
            "SELECT version FROM flyway_schema_history", String.class));
        assertThat(versions).contains("1", "2", "3", "4", "5", "6", "7");

        Set<String> tables = new HashSet<>(jdbcTemplate.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()", String.class));
        assertThat(tables).contains(
            "note", "user", "operation_log", "site_config", "demo_config", "demo_release", "demo_session",
            "async_task", "agent_run", "agent_run_event", "agent_pending_action", "ai_config");

        Integer noteVersionColumns = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM information_schema.columns "
                + "WHERE table_schema = DATABASE() AND table_name = 'note' AND column_name = 'version'",
            Integer.class);
        assertThat(noteVersionColumns).isEqualTo(1);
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
            "INSERT IGNORE INTO `user` (`id`, `username`, `password`, `email`) "
                + "VALUES (?, ?, 'smoke', ?)",
            userId, "smoke-user-" + userId, "smoke-" + userId + "@test.local");
    }
}
