package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoResetResponse;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoSessionResetService {

    private static final long CONFIG_ID = 1L;

    private final DemoAccessPolicy accessPolicy;
    private final DemoConfigMapper demoConfigMapper;
    private final DemoReleaseMapper demoReleaseMapper;
    private final DemoSessionMapper demoSessionMapper;
    private final DemoSnapshotAssembler snapshotAssembler;
    private final DemoSnapshotCodec snapshotCodec;
    private final DemoWorkspaceDataCleaner dataCleaner;
    private final DemoResources resources;
    private final DemoWorkspaceCloner workspaceCloner;
    private final DemoWorkspaceResetter workspaceResetter;
    private final DemoWorkspaceBaselineCodec baselineCodec;
    private final DemoWorkspaceResourceCleaner resourceCleaner;

    public DemoSessionResetService(
            DemoAccessPolicy accessPolicy,
            DemoConfigMapper demoConfigMapper,
            DemoReleaseMapper demoReleaseMapper,
            DemoSessionMapper demoSessionMapper,
            DemoSnapshotAssembler snapshotAssembler,
            DemoSnapshotCodec snapshotCodec,
            DemoWorkspaceDataCleaner dataCleaner,
            DemoResources resources,
            DemoWorkspaceCloner workspaceCloner,
            DemoWorkspaceResetter workspaceResetter,
            DemoWorkspaceBaselineCodec baselineCodec,
            DemoWorkspaceResourceCleaner resourceCleaner) {
        this.accessPolicy = accessPolicy;
        this.demoConfigMapper = demoConfigMapper;
        this.demoReleaseMapper = demoReleaseMapper;
        this.demoSessionMapper = demoSessionMapper;
        this.snapshotAssembler = snapshotAssembler;
        this.snapshotCodec = snapshotCodec;
        this.dataCleaner = dataCleaner;
        this.resources = resources;
        this.workspaceCloner = workspaceCloner;
        this.workspaceResetter = workspaceResetter;
        this.baselineCodec = baselineCodec;
        this.resourceCleaner = resourceCleaner;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoResetResponse reset() {
        DemoSessionEntity current = accessPolicy.requireActiveSession();
        DemoSessionEntity session = demoSessionMapper.lockForCleanup(current.getId());
        if (session == null
                || !"ACTIVE".equals(session.getStatus())
                || session.getExpiresAt().isBefore(LocalDateTime.now()))
            throw new com.natsu.lightbox.common.exception.BusinessException(
                    com.natsu.lightbox.common.ResultCode.CONFLICT, "演示会话已失效");
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        DemoWorkspaceSnapshot snapshot = resolveSnapshot(session, config);
        DemoWorkspaceBaseline baseline = baselineCodec.read(session.getBaselineJson());
        Long defaultNoteId;
        if (baseline != null && session.getPreparedAt() != null) {
            resources.queueSessionUploads(session.getUserId());
            workspaceResetter.restore(session.getUserId(), snapshot, baseline, session.getPreparedAt());
            defaultNoteId = session.getDefaultNoteId();
            if (defaultNoteId == null) {
                defaultNoteId = resolveDefaultNoteId(config.getDefaultNoteKey(), baseline.noteIds());
            }
        } else {
            resources.queueCurrentImages(session.getUserId());
            dataCleaner.clearWorkspace(session.getUserId());
            // Resource deletion is durable and occurs only after commit; rollback keeps old files.
            DemoCloneResult cloneResult = workspaceCloner.clone(snapshot, session.getUserId());
            defaultNoteId = resolveDefaultNoteId(config.getDefaultNoteKey(), cloneResult.noteIds());
        }
        // The cloner and resetter write rows directly, so cached lists would keep showing old data.
        resourceCleaner.cleanupWorkspace(session.getUserId());
        session.setLastSeenAt(LocalDateTime.now());
        demoSessionMapper.updateById(session);
        return new DemoResetResponse(defaultNoteId);
    }

    private DemoWorkspaceSnapshot resolveSnapshot(DemoSessionEntity session, DemoConfigEntity config) {
        if (session.getReleaseId() != null) {
            DemoReleaseEntity release = demoReleaseMapper.selectById(session.getReleaseId());
            if (release == null) {
                throw new IllegalStateException("Demo release is missing");
            }
            snapshotCodec.verify(release.getSnapshotJson(), release.getChecksum());
            return snapshotCodec.read(release.getSnapshotJson());
        }
        if (config.getTemplateUserId() == null) {
            throw new IllegalStateException("Demo template workspace has not been created");
        }
        return snapshotAssembler.capture(config.getTemplateUserId());
    }

    private Long resolveDefaultNoteId(String defaultNoteKey, Map<String, Long> noteIds) {
        if (defaultNoteKey == null || defaultNoteKey.isBlank() || noteIds == null || noteIds.isEmpty()) {
            return null;
        }
        return noteIds.get(defaultNoteKey);
    }
}
