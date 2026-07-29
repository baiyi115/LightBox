package com.natsu.lightbox.service.demo;

import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoResetResponse;
import java.time.LocalDateTime;
import java.util.List;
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
    private final DemoWorkspaceResourceCleaner resourceCleaner;
    private final DemoWorkspaceCloner workspaceCloner;

    public DemoSessionResetService(DemoAccessPolicy accessPolicy,
                                   DemoConfigMapper demoConfigMapper,
                                   DemoReleaseMapper demoReleaseMapper,
                                   DemoSessionMapper demoSessionMapper,
                                   DemoSnapshotAssembler snapshotAssembler,
                                   DemoSnapshotCodec snapshotCodec,
                                   DemoWorkspaceDataCleaner dataCleaner,
                                   DemoWorkspaceResourceCleaner resourceCleaner,
                                   DemoWorkspaceCloner workspaceCloner) {
        this.accessPolicy = accessPolicy;
        this.demoConfigMapper = demoConfigMapper;
        this.demoReleaseMapper = demoReleaseMapper;
        this.demoSessionMapper = demoSessionMapper;
        this.snapshotAssembler = snapshotAssembler;
        this.snapshotCodec = snapshotCodec;
        this.dataCleaner = dataCleaner;
        this.resourceCleaner = resourceCleaner;
        this.workspaceCloner = workspaceCloner;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoResetResponse reset() {
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        DemoWorkspaceSnapshot snapshot = resolveSnapshot(session, config);
        List<Long> previousNoteIds = dataCleaner.clearWorkspace(session.getUserId());
        resourceCleaner.cleanupWorkspace(session.getUserId(), previousNoteIds);
        DemoCloneResult cloneResult = workspaceCloner.clone(snapshot, session.getUserId());
        session.setLastSeenAt(LocalDateTime.now());
        demoSessionMapper.updateById(session);
        return new DemoResetResponse(resolveDefaultNoteId(config.getDefaultNoteKey(), cloneResult.noteIds()));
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
