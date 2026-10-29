package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.metrics.LightboxMetrics;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.vo.DemoSessionStatusResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class DemoSessionLifecycleService {

    private static final int CLEANUP_BATCH_SIZE = 100;

    private final DemoAccessPolicy accessPolicy;
    private final DemoSessionMapper demoSessionMapper;
    private final DemoWorkspaceDataCleaner dataCleaner;
    private final DemoWorkspaceResourceCleaner resourceCleaner;
    private final LightboxMetrics metrics;

    @Autowired
    public DemoSessionLifecycleService(DemoAccessPolicy accessPolicy,
                                       DemoSessionMapper demoSessionMapper,
                                       DemoWorkspaceDataCleaner dataCleaner,
                                       DemoWorkspaceResourceCleaner resourceCleaner,
                                       @Autowired(required = false) LightboxMetrics metrics) {
        this.accessPolicy = accessPolicy;
        this.demoSessionMapper = demoSessionMapper;
        this.dataCleaner = dataCleaner;
        this.resourceCleaner = resourceCleaner;
        this.metrics = metrics != null ? metrics : new LightboxMetrics(null);
    }

    public DemoSessionLifecycleService(DemoAccessPolicy accessPolicy,
                                       DemoSessionMapper demoSessionMapper,
                                       DemoWorkspaceDataCleaner dataCleaner,
                                       DemoWorkspaceResourceCleaner resourceCleaner) {
        this(accessPolicy, demoSessionMapper, dataCleaner, resourceCleaner, null);
    }

    public DemoSessionStatusResponse status() {
        return toResponse(accessPolicy.requireActiveSession());
    }

    public DemoSessionStatusResponse heartbeat() {
        DemoSessionEntity session = accessPolicy.requireActiveSession();
        session.setLastSeenAt(LocalDateTime.now());
        if (demoSessionMapper.touchActive(session.getId(), session.getLastSeenAt()) != 1)
            throw new com.natsu.lightbox.common.exception.BusinessException(com.natsu.lightbox.common.ResultCode.CONFLICT, "演示会话已失效");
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
        long startNanos = System.nanoTime();
        List<DemoSessionEntity> expired = demoSessionMapper.selectList(
            new LambdaQueryWrapper<DemoSessionEntity>()
                .and(w -> w.eq(DemoSessionEntity::getStatus, "ACTIVE").le(DemoSessionEntity::getExpiresAt, LocalDateTime.now())
                    .or(x -> x.eq(DemoSessionEntity::getStatus, "CLEANING").le(DemoSessionEntity::getCleaningUntil, LocalDateTime.now())))
                .orderByAsc(DemoSessionEntity::getExpiresAt)
                .last("LIMIT " + CLEANUP_BATCH_SIZE));
        try {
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
        } finally {
            metrics.recordDemoSessionCleanupTime(Duration.ofNanos(System.nanoTime() - startNanos));
        }
    }

    private void cleanupClaimed(String sessionId) {
        try {
            DemoCleanupTarget target = dataCleaner.deleteSession(sessionId);
            resourceCleaner.cleanup(target);
        } catch (RuntimeException ex) {
            // Leave the expiring claim for the next recovery sweep.
            throw ex;
        }
    }

    private DemoSessionStatusResponse toResponse(DemoSessionEntity session) {
        return new DemoSessionStatusResponse(
            session.getId(), session.getStatus(), session.getLastSeenAt(), session.getExpiresAt());
    }
}
