package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.mapper.UserMapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(MockitoExtension.class)
class DemoWorkspacePoolServiceTest {

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @Mock
    private DemoReleaseMapper demoReleaseMapper;

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private OperationLogMapper operationLogMapper;

    @Mock
    private DemoWorkspaceCloner workspaceCloner;

    @Mock
    private DemoWorkspaceResetter workspaceResetter;

    @Mock
    private DemoWorkspaceBaselineCodec baselineCodec;

    @Mock
    private DemoSnapshotCodec snapshotCodec;

    @Mock
    private DemoWorkspaceDataCleaner dataCleaner;

    @Mock
    private DemoWorkspaceResourceCleaner resourceCleaner;

    @Mock
    private DemoResources resources;

    @Mock
    private DemoSnapshotAssembler snapshotAssembler;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private PlatformTransactionManager transactionManager;

    private DemoWorkspacePoolService service;

    @AfterEach
    void tearDown() {
        if (service != null) {
            service.shutdown();
        }
    }

    @Test
    void recycleQueuedDuringACloneRunsBeforeTheNextFill() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<String> order = Collections.synchronizedList(new ArrayList<>());

        when(demoSessionMapper.selectById("slow")).thenAnswer(invocation -> {
            order.add("slow");
            started.countDown();
            release.await(10, TimeUnit.SECONDS);
            return null;
        });
        when(demoSessionMapper.selectById("queued")).thenAnswer(invocation -> {
            order.add("queued");
            return null;
        });
        when(demoConfigMapper.selectById(1L)).thenAnswer(invocation -> {
            order.add("fill");
            return null;
        });
        service = newService();

        service.scheduleRecycle("slow");
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        // Queued while the worker is busy: the recycle must go first.
        service.scheduleRecycle("queued");
        service.ensureWarmAsync();
        release.countDown();

        long deadline = System.currentTimeMillis() + 5000;
        while (!order.contains("fill") && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertThat(order).containsExactly("slow", "queued", "fill");
    }

    @Test
    void aSessionThatIsNotRecyclableIsDiscarded() throws Exception {
        DemoSessionEntity preview = new DemoSessionEntity();
        preview.setId("preview");
        preview.setType("PREVIEW");
        when(demoSessionMapper.selectById("preview")).thenReturn(preview);
        service = newService();

        service.scheduleRecycle("preview");

        long deadline = System.currentTimeMillis() + 5000;
        while (org.mockito.Mockito.mockingDetails(dataCleaner).getInvocations().isEmpty()
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        org.mockito.Mockito.verify(dataCleaner).deleteSession("preview");
    }

    @Test
    void cleanupStaleDiscardsWarmWorkspacesAboveTheTarget() {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setEnabled(true);
        config.setPublishedReleaseId(5L);
        DemoSessionEntity surplus = new DemoSessionEntity();
        surplus.setId("surplus");
        surplus.setStatus("READY");
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoSessionMapper.selectList(org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(), List.of(), List.of(), List.of(surplus));
        when(demoSessionMapper.countReady(org.mockito.ArgumentMatchers.eq(5L), org.mockito.ArgumentMatchers.any()))
                .thenReturn(3L);
        when(demoSessionMapper.claimReadyForCleanup("surplus")).thenReturn(1);
        service = newService();

        assertThat(service.cleanupStale()).isEqualTo(1);

        org.mockito.Mockito.verify(dataCleaner).deleteSession("surplus");
    }

    @Test
    void previewShouldAnswerWhileTheCloneStillRunsOnTheWorker() throws Exception {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setTemplateUserId(5L);
        config.setSessionTtlMinutes(120);
        config.setDefaultNoteKey("28");
        config.setCapabilitiesJson("{\"NOTE_EDIT\":true}");
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(passwordEncoder.encode(org.mockito.ArgumentMatchers.any())).thenReturn("hash");
        when(userMapper.insert(org.mockito.ArgumentMatchers.any(com.natsu.lightbox.entity.UserEntity.class)))
                .thenAnswer(invocation -> {
                    com.natsu.lightbox.entity.UserEntity user = invocation.getArgument(0);
                    user.setId(500L);
                    return 1;
                });
        java.util.concurrent.atomic.AtomicReference<DemoSessionEntity> saved =
                new java.util.concurrent.atomic.AtomicReference<>();
        when(demoSessionMapper.insert(org.mockito.ArgumentMatchers.any(DemoSessionEntity.class)))
                .thenAnswer(invocation -> {
                    saved.set(invocation.getArgument(0));
                    return 1;
                });
        when(demoSessionMapper.selectById(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> saved.get());
        DemoWorkspaceSnapshot snapshot = new DemoWorkspaceSnapshot(
                1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        when(snapshotAssembler.capture(5L)).thenReturn(snapshot);
        CountDownLatch cloned = new CountDownLatch(1);
        when(workspaceCloner.clone(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> {
                    cloned.countDown();
                    return new DemoCloneResult(
                            java.util.Map.of(), java.util.Map.of(), java.util.Map.of("28", 900L), java.util.Map.of());
                });
        service = newService();

        var prepared = service.schedulePreview("127.0.0.1");

        assertThat(prepared.status()).isEqualTo("PREPARING");
        assertThat(prepared.accessToken()).isNull();
        assertThat(cloned.await(5, TimeUnit.SECONDS)).isTrue();
        // The worker flips the entity in memory before it writes the row, so wait
        // for the whole mutation rather than just the status field.
        long deadline = System.currentTimeMillis() + 5000;
        while (saved.get().getDefaultNoteId() == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(10);
        }
        assertThat(saved.get().getStatus()).isEqualTo("ACTIVE");
        assertThat(saved.get().getDefaultNoteId()).isEqualTo(900L);
        assertThat(saved.get().getType()).isEqualTo("PREVIEW");
    }

    private DemoWorkspacePoolService newService() {
        return new DemoWorkspacePoolService(
                demoConfigMapper,
                demoReleaseMapper,
                demoSessionMapper,
                userMapper,
                operationLogMapper,
                workspaceCloner,
                workspaceResetter,
                baselineCodec,
                snapshotCodec,
                dataCleaner,
                resourceCleaner,
                resources,
                snapshotAssembler,
                passwordEncoder,
                transactionManager,
                true,
                2,
                720);
    }
}
