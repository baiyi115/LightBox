package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoSessionResetServiceTest {

    @Mock
    private DemoAccessPolicy accessPolicy;

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @Mock
    private DemoReleaseMapper demoReleaseMapper;

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @Mock
    private DemoSnapshotAssembler snapshotAssembler;

    @Mock
    private DemoSnapshotCodec snapshotCodec;

    @Mock
    private DemoWorkspaceDataCleaner dataCleaner;

    @Mock
    private DemoWorkspaceResourceCleaner resourceCleaner;

    @Mock
    private DemoWorkspaceCloner workspaceCloner;

    @Mock
    private DemoWorkspaceResetter workspaceResetter;

    @Mock
    private DemoWorkspaceBaselineCodec baselineCodec;

    @Mock
    private DemoResources resources;

    private DemoSessionResetService resetService;

    @BeforeEach
    void setUp() {
        resetService = new DemoSessionResetService(
                accessPolicy,
                demoConfigMapper,
                demoReleaseMapper,
                demoSessionMapper,
                snapshotAssembler,
                snapshotCodec,
                dataCleaner,
                resources,
                workspaceCloner,
                workspaceResetter,
                baselineCodec,
                resourceCleaner);
    }

    @Test
    void resetShouldRecloneSessionsWithoutABaseline() {
        DemoSessionEntity session = session();
        session.setDefaultNoteId(200L);
        when(demoSessionMapper.lockForCleanup("session-1")).thenReturn(session);
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setDefaultNoteKey("welcome");
        DemoReleaseEntity release = release();
        DemoWorkspaceSnapshot snapshot = emptySnapshot();
        when(accessPolicy.requireActiveSession()).thenReturn(session);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoReleaseMapper.selectById(5L)).thenReturn(release);
        when(snapshotCodec.read("snapshot")).thenReturn(snapshot);
        when(baselineCodec.read(null)).thenReturn(null);
        when(workspaceCloner.clone(snapshot, 10L))
                .thenReturn(new DemoCloneResult(Map.of(), Map.of(), Map.of("welcome", 200L), Map.of()));

        var response = resetService.reset();

        verify(snapshotCodec).verify("snapshot", "checksum");
        verify(resources).queueCurrentImages(10L);
        verify(dataCleaner).clearWorkspace(10L);
        verify(resourceCleaner).cleanupWorkspace(10L);
        verify(demoSessionMapper).updateById(session);
        assertThat(response.defaultNoteId()).isEqualTo(200L);
    }

    @Test
    void resetShouldRestoreWarmWorkspaceInPlace() {
        DemoSessionEntity session = session();
        session.setBaselineJson("baseline");
        session.setDefaultNoteId(200L);
        when(demoSessionMapper.lockForCleanup("session-1")).thenReturn(session);
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setDefaultNoteKey("welcome");
        DemoReleaseEntity release = release();
        DemoWorkspaceSnapshot snapshot = emptySnapshot();
        DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(Map.of("welcome", 200L), Map.of(), Map.of());
        when(accessPolicy.requireActiveSession()).thenReturn(session);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoReleaseMapper.selectById(5L)).thenReturn(release);
        when(snapshotCodec.read("snapshot")).thenReturn(snapshot);
        when(baselineCodec.read("baseline")).thenReturn(baseline);

        var response = resetService.reset();

        verify(workspaceResetter).restore(10L, snapshot, baseline, session.getPreparedAt());
        verify(resources).queueSessionUploads(10L);
        verify(workspaceCloner, never()).clone(any(), eq(10L));
        verify(dataCleaner, never()).clearWorkspace(10L);
        assertThat(response.defaultNoteId()).isEqualTo(200L);
    }

    private DemoSessionEntity session() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("session-1");
        session.setUserId(10L);
        session.setReleaseId(5L);
        session.setStatus("ACTIVE");
        session.setExpiresAt(LocalDateTime.now().plusHours(1));
        session.setPreparedAt(LocalDateTime.now().minusMinutes(5));
        return session;
    }

    private DemoReleaseEntity release() {
        DemoReleaseEntity release = new DemoReleaseEntity();
        release.setId(5L);
        release.setSnapshotJson("snapshot");
        release.setChecksum("checksum");
        return release;
    }

    private DemoWorkspaceSnapshot emptySnapshot() {
        return new DemoWorkspaceSnapshot(
                1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
