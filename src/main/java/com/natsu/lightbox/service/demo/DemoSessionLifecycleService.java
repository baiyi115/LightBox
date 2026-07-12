package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoSessionStatusResponse;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class DemoSessionLifecycleService {

    private static final int CLEANUP_BATCH_SIZE = 100;

    private final DemoAccessPolicy accessPolicy;
    private final DemoSessionMapper demoSessionMapper;
    private final DemoWorkspaceDataCleaner dataCleaner;
    private final DemoWorkspaceResourceCleaner resourceCleaner;

    public DemoSessionLifecycleService(DemoAccessPolicy accessPolicy,
                                       DemoSessionMapper demoSessionMapper,
                                       DemoWorkspaceDataCleaner dataCleaner,
                                       DemoWorkspaceResourceCleaner resourceCleaner) {
        this.accessPolicy = accessPolicy;
        this.demoSessionMapper = demoSessionMapper;
        this.dataCleaner = dataCleaner;
        this.resourceCleaner = resourceCleaner;
    }

    public DemoSessionStatusResponse status() {
        return toResponse(accessPolicy.requireActiveSession());
    }

    public DemoSessionStatusResponse heartbeat() {
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        session.setLastSeenAt(LocalDateTime.now());
        demoSessionMapper.updateById(session);
        return toResponse(session);
    }

    public void close() {
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        if (demoSessionMapper.claimForCleanup(session.getId()) == 0) {
            return;
        }
        cleanupClaimed(session.getId());
    }

    public int revokeAllActive() {
        List<DemoSessionEntity> active = demoSessionMapper.selectList(
            new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, "ACTIVE")
                .orderByAsc(DemoSessionEntity::getCreatedAt)
                .last("LIMIT " + CLEANUP_BATCH_SIZE));
        int revoked = 0;
        for (DemoSessionEntity session : active) {
            if (demoSessionMapper.claimForCleanup(session.getId()) == 0) {
                continue;
            }
            cleanupClaimed(session.getId());
            revoked++;
        }
        return revoked;
    }

    public long countActiveSessions() {
        return demoSessionMapper.selectCount(new LambdaQueryWrapper<DemoSessionEntity>()
            .eq(DemoSessionEntity::getStatus, "ACTIVE")
            .gt(DemoSessionEntity::getExpiresAt, LocalDateTime.now()));
    }

    public long countActiveSessions(String type) {
        return demoSessionMapper.selectCount(new LambdaQueryWrapper<DemoSessionEntity>()
            .eq(DemoSessionEntity::getStatus, "ACTIVE")
            .eq(DemoSessionEntity::getType, type)
            .gt(DemoSessionEntity::getExpiresAt, LocalDateTime.now()));
    }

    public void cleanupExpired() {
        List<DemoSessionEntity> expired = demoSessionMapper.selectList(
            new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, "ACTIVE")
                .le(DemoSessionEntity::getExpiresAt, LocalDateTime.now())
                .orderByAsc(DemoSessionEntity::getExpiresAt)
                .last("LIMIT " + CLEANUP_BATCH_SIZE));
        for (DemoSessionEntity session : expired) {
            if (demoSessionMapper.claimForCleanup(session.getId()) == 0) {
                continue;
            }
            try {
                cleanupClaimed(session.getId());
            } catch (RuntimeException ex) {
                log.warn("Failed to clean expired Demo session, sessionId={}", session.getId(), ex);
            }
        }
    }

    private void cleanupClaimed(String sessionId) {
        try {
            DemoCleanupTarget target = dataCleaner.deleteSession(sessionId);
            resourceCleaner.cleanup(target);
        } catch (RuntimeException ex) {
            demoSessionMapper.releaseCleanupClaim(sessionId);
            throw ex;
        }
    }

    private DemoSessionStatusResponse toResponse(DemoSessionEntity session) {
        return new DemoSessionStatusResponse(
            session.getId(), session.getStatus(), session.getLastSeenAt(), session.getExpiresAt());
    }
}
