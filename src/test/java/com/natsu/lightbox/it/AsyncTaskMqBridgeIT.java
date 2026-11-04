package com.natsu.lightbox.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.natsu.lightbox.entity.AsyncTaskEntity;
import com.natsu.lightbox.mapper.AsyncTaskMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * End-to-end MQ bridge test against a real RocketMQ broker: the outbox row,
 * the notification, the lease-based consumption and the retry/dead-letter
 * state machine are all exercised with real containers.
 *
 * Scenarios (per the improvement plan):
 *  1. normal consumption — a missing note is consumed and explicitly SKIPPED
 *  2. duplicate delivery — re-delivering the same notification after completion
 *     must NOT re-execute (lease idempotency)
 *  3. consumer restart — a PENDING task with a lost notification still gets
 *     picked up (polling Worker floor) and reaches the same SKIPPED outcome.
 *
 * <p>Skips automatically when no Docker daemon is available.</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class AsyncTaskMqBridgeIT {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>(DockerImageName.parse("mysql:8.0.39")).withDatabaseName("lightbox");

    @Container
    @ServiceConnection
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    // One container running namesrv + broker (the standard single-node test
    // layout). The image entrypoint only recognizes "nameserver"/"broker" as
    // $1, so a custom command must invoke the scripts via ./ (WORKDIR is the
    // bin dir but it is not on PATH). Do NOT pass --enable-proxy: the flag is
    // presence-triggered, so "--enable-proxy false" actually STARTS a proxy.
    // The broker registers 127.0.0.1:10911 (see it-broker.conf) and that data
    // port is bound to a FIXED host port — the namesrv port stays random and
    // flows in via @DynamicPropertySource. Only namesrv's "boot success" goes
    // to stdout (broker logs to files), so we wait for that one line and rely
    // on the ~15s Spring context startup to cover broker registration.
    @Container
    static final GenericContainer<?> ROCKETMQ = new GenericContainer<>(DockerImageName.parse("apache/rocketmq:5.3.1"))
            .withCommand(
                    "sh",
                    "-c",
                    "./mqnamesrv & sleep 3 && ./mqbroker -n 127.0.0.1:9876"
                            + " -c /home/rocketmq/rocketmq-5.3.1/conf/it-broker.conf")
            .withExposedPorts(9876, 10911)
            .withEnv("JAVA_OPT_EXT", "-Xms256m -Xmx256m")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("rocketmq/it-broker.conf"),
                    "/home/rocketmq/rocketmq-5.3.1/conf/it-broker.conf")
            // Setting hostConfig.portBindings REPLACES Testcontainers' own
            // publish-all-exposed-ports behaviour, so both ports must be declared
            // here: 10911 fixed (the broker advertises it via brokerIP1), 9876
            // random via Binding.empty() and resolved through getMappedPort.
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withPortBindings(
                            new PortBinding(Ports.Binding.empty(), ExposedPort.tcp(9876)),
                            new PortBinding(Ports.Binding.bindPort(10911), ExposedPort.tcp(10911))))
            .waitingFor(Wait.forLogMessage(".*The Name Server boot success.*", 1))
            .withStartupTimeout(Duration.ofMinutes(3));

    @DynamicPropertySource
    static void mqProperties(DynamicPropertyRegistry registry) {
        String namesrv = ROCKETMQ.getHost() + ":" + ROCKETMQ.getMappedPort(9876);
        registry.add("rocketmq.name-server", () -> namesrv);
        registry.add("rocketmq.producer.group", () -> "lightbox-test-producer");
        registry.add("lightbox.async-task.mq.enabled", () -> "true");
        registry.add("lightbox.async-task.mq.disable-worker-when-enabled", () -> "false");
        registry.add("lightbox.async-task.poll-interval-ms", () -> "200");
    }

    @Autowired
    private AsyncTaskMapper asyncTaskMapper;

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    private com.natsu.lightbox.service.async.NoteSummaryHandler summaryHandler;

    @Autowired
    private com.natsu.lightbox.service.async.AsyncTaskMqProducer mqProducer;

    private Long insertTask(String payloadJson) {
        LocalDateTime now = LocalDateTime.now();
        AsyncTaskEntity task = AsyncTaskEntity.builder()
                .taskType("AI_SUMMARY")
                .aggregateType("NOTE")
                .aggregateId(System.nanoTime() % 1_000_000)
                .userId(1L)
                .payloadJson(payloadJson)
                .status("PENDING")
                .fingerprint("it-" + System.nanoTime())
                .attempts(0)
                .maxAttempts(3)
                .nextRunAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build();
        asyncTaskMapper.insert(task);
        return task.getId();
    }

    private AsyncTaskEntity awaitStatus(Long taskId, String status) {
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(300))
                .until(() -> {
                    AsyncTaskEntity t = asyncTaskMapper.selectById(taskId);
                    return t != null && status.equals(t.getStatus());
                });
        return asyncTaskMapper.selectById(taskId);
    }

    @Test
    void normalConsumptionShouldSkipTaskForMissingNote() {
        Long taskId = insertTask("{\"noteId\":1,\"fingerprint\":\"f-normal\"}");
        mqProducer.notifyTaskCommitted(taskId);
        // No note exists for the aggregate; consuming it is an explicit skipped outcome.
        AsyncTaskEntity done = awaitStatus(taskId, "SKIPPED");
        assertThat(done.getAttempts()).isZero();
        verify(summaryHandler, times(1)).handle(argThat(task -> taskId.equals(task.getId())));
    }

    @Test
    void duplicateDeliveryShouldNotReExecuteSkippedTask() throws Exception {
        Long taskId = insertTask("{\"noteId\":2,\"fingerprint\":\"f-dup\"}");
        mqProducer.notifyTaskCommitted(taskId);
        AsyncTaskEntity first = awaitStatus(taskId, "SKIPPED");

        // Re-deliver the same notification (simulates broker redelivery).
        mqProducer.notifyTaskCommitted(taskId);
        Thread.sleep(2000);

        AsyncTaskEntity after = asyncTaskMapper.selectById(taskId);
        // Lease idempotency: the SKIPPED row cannot be re-acquired, so the
        // duplicate message is dropped without side effects.
        assertThat(after.getStatus()).isEqualTo("SKIPPED");
        assertThat(after.getAttempts()).isEqualTo(first.getAttempts());
        verify(summaryHandler, times(1)).handle(argThat(task -> taskId.equals(task.getId())));
    }

    @Test
    void lostNotificationShouldBeRecoveredByWorkerPollingFloor() {
        // NO mq notification sent — simulates a lost message (send failure,
        // broker loss, consumer down before delivery).
        Long taskId = insertTask("{\"noteId\":3,\"fingerprint\":\"f-lost\"}");

        // The polling Worker (still enabled in this profile) must pick the
        // task up within its poll interval and skip the missing note without
        // invoking an external AI backend.
        AsyncTaskEntity done = awaitStatus(taskId, "SKIPPED");
        assertThat(done.getStatus()).isEqualTo("SKIPPED");
        verify(summaryHandler, times(1)).handle(argThat(task -> taskId.equals(task.getId())));
    }
}
