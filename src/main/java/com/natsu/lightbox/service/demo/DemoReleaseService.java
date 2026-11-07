package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.vo.DemoReleaseResponse;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoReleaseService {

    private static final long CONFIG_ID = 1L;
    private static final String PUBLISHED = "PUBLISHED";
    private static final String ARCHIVED = "ARCHIVED";

    private final DemoConfigMapper demoConfigMapper;
    private final DemoReleaseMapper demoReleaseMapper;
    private final DemoSnapshotAssembler snapshotAssembler;
    private final DemoSnapshotCodec snapshotCodec;
    private final DemoResources resources;
    private final DemoWorkspacePoolService poolService;

    public DemoReleaseService(
            DemoConfigMapper demoConfigMapper,
            DemoReleaseMapper demoReleaseMapper,
            DemoSnapshotAssembler snapshotAssembler,
            DemoSnapshotCodec snapshotCodec,
            DemoResources resources,
            DemoWorkspacePoolService poolService) {
        this.resources = resources;
        this.demoConfigMapper = demoConfigMapper;
        this.demoReleaseMapper = demoReleaseMapper;
        this.snapshotAssembler = snapshotAssembler;
        this.snapshotCodec = snapshotCodec;
        this.poolService = poolService;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoReleaseResponse publish(Long actorUserId) {
        DemoConfigEntity config = requireConfig();
        if (config.getTemplateUserId() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "Demo template workspace has not been created");
        }

        DemoReleaseEntity latest = demoReleaseMapper.selectOne(new LambdaQueryWrapper<DemoReleaseEntity>()
                .orderByDesc(DemoReleaseEntity::getVersion)
                .last("LIMIT 1"));
        DemoWorkspaceSnapshot snapshot = snapshotAssembler.capture(config.getTemplateUserId());
        snapshot = resources.prepare(snapshot, config.getTemplateUserId(), true);
        String snapshotJson = snapshotCodec.write(snapshot);
        LocalDateTime now = LocalDateTime.now();

        archiveCurrent(config.getPublishedReleaseId());

        DemoReleaseEntity release = new DemoReleaseEntity();
        release.setVersion(latest == null ? 1 : latest.getVersion() + 1);
        release.setSnapshotSchemaVersion(snapshot.schemaVersion());
        release.setSnapshotJson(snapshotJson);
        release.setChecksum(snapshotCodec.checksum(snapshotJson));
        release.setStatus(PUBLISHED);
        release.setCreatedBy(actorUserId);
        release.setCreatedAt(now);
        release.setPublishedAt(now);
        demoReleaseMapper.insert(release);

        config.setPublishedReleaseId(release.getId());
        config.setUpdatedBy(actorUserId);
        config.setUpdatedAt(now);
        demoConfigMapper.updateById(config);
        // Warm workspaces still hold the previous release; refill for the new one.
        poolService.warmAfterCommit();
        return toResponse(release);
    }

    public List<DemoReleaseResponse> listReleases() {
        return demoReleaseMapper
                .selectList(new LambdaQueryWrapper<DemoReleaseEntity>().orderByDesc(DemoReleaseEntity::getVersion))
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoReleaseResponse rollback(Long releaseId, Long actorUserId) {
        DemoConfigEntity config = requireConfig();
        DemoReleaseEntity target = demoReleaseMapper.selectById(releaseId);
        if (target == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "Demo release not found");
        }
        snapshotCodec.verify(target.getSnapshotJson(), target.getChecksum());
        LocalDateTime now = LocalDateTime.now();
        archiveCurrent(config.getPublishedReleaseId());
        if (!PUBLISHED.equals(target.getStatus())) {
            target.setStatus(PUBLISHED);
            target.setPublishedAt(now);
            demoReleaseMapper.updateById(target);
        }
        config.setPublishedReleaseId(target.getId());
        config.setUpdatedBy(actorUserId);
        config.setUpdatedAt(now);
        demoConfigMapper.updateById(config);
        poolService.warmAfterCommit();
        return toResponse(target);
    }

    private DemoConfigEntity requireConfig() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null) {
            throw new IllegalStateException("Demo configuration is missing");
        }
        return config;
    }

    private void archiveCurrent(Long releaseId) {
        if (releaseId == null) {
            return;
        }
        DemoReleaseEntity current = demoReleaseMapper.selectById(releaseId);
        if (current != null && PUBLISHED.equals(current.getStatus())) {
            current.setStatus(ARCHIVED);
            demoReleaseMapper.updateById(current);
        }
    }

    private DemoReleaseResponse toResponse(DemoReleaseEntity entity) {
        return new DemoReleaseResponse(
                entity.getId(),
                entity.getVersion(),
                entity.getSnapshotSchemaVersion(),
                entity.getChecksum(),
                entity.getStatus(),
                entity.getCreatedBy(),
                entity.getCreatedAt(),
                entity.getPublishedAt());
    }
}
