package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.DemoPoolStatusResponse;
import com.natsu.lightbox.vo.DemoPreviewSessionResponse;
import jakarta.annotation.PreDestroy;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Keeps a small number of fully cloned Demo workspaces ready, so entering the
 * Demo is one claim instead of a two-minute clone in the request path.
 *
 * <p>Only one worker clones or restores at a time. The server this runs on has
 * little headroom, and parallel clones were what previously saturated MySQL and
 * swap while visitors were waiting on the login page.
 */
@Slf4j
@Service
public class DemoWorkspacePoolService {

    private static final long CONFIG_ID = 1L;
    private static final String PUBLIC = "PUBLIC";
    private static final String PREVIEW = "PREVIEW";
    private static final String PREPARING = "PREPARING";
    private static final String READY = "READY";
    private static final String ACTIVE = "ACTIVE";
    private static final String CLEANING = "CLEANING";
    private static final int STUCK_PREPARING_MINUTES = 30;
    /** A recycle returns a workspace to the pool; a fill adds a new one. */
    private static final int RECYCLE_PRIORITY = 0;
    /** Someone is waiting on a preview clone, so it goes ahead of pool warming. */
    private static final int PREVIEW_PRIORITY = 1;

    private static final int FILL_PRIORITY = 2;

    private final DemoConfigMapper demoConfigMapper;
    private final DemoReleaseMapper demoReleaseMapper;
    private final DemoSessionMapper demoSessionMapper;
    private final UserMapper userMapper;
    private final OperationLogMapper operationLogMapper;
    private final DemoWorkspaceCloner workspaceCloner;
    private final DemoWorkspaceResetter workspaceResetter;
    private final DemoWorkspaceBaselineCodec baselineCodec;
    private final DemoSnapshotCodec snapshotCodec;
    private final DemoWorkspaceDataCleaner dataCleaner;
    private final DemoWorkspaceResourceCleaner resourceCleaner;
    private final DemoResources resources;
    private final DemoSnapshotAssembler snapshotAssembler;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    private final AtomicBoolean warming = new AtomicBoolean();
    private final AtomicLong taskSequence = new AtomicLong();
    // One worker: the server has little free memory and two concurrent clones were
    // what previously saturated MySQL. A priority queue keeps a recycle - a few
    // seconds of diff - ahead of the multi-minute clone that would otherwise
    // strand a workspace in CLEANING behind it.
    private final ExecutorService worker = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new PriorityBlockingQueue<>(),
            runnable -> {
                Thread thread = new Thread(runnable, "demo-workspace-pool");
                thread.setDaemon(true);
                return thread;
            });

    private final boolean enabled;
    private final int targetSize;
    private final int idleMinutes;

    public DemoWorkspacePoolService(
            DemoConfigMapper demoConfigMapper,
            DemoReleaseMapper demoReleaseMapper,
            DemoSessionMapper demoSessionMapper,
            UserMapper userMapper,
            OperationLogMapper operationLogMapper,
            DemoWorkspaceCloner workspaceCloner,
            DemoWorkspaceResetter workspaceResetter,
            DemoWorkspaceBaselineCodec baselineCodec,
            DemoSnapshotCodec snapshotCodec,
            DemoWorkspaceDataCleaner dataCleaner,
            DemoWorkspaceResourceCleaner resourceCleaner,
            DemoResources resources,
            DemoSnapshotAssembler snapshotAssembler,
            PasswordEncoder passwordEncoder,
            PlatformTransactionManager transactionManager,
            @Value("${lightbox.demo.pool.enabled:true}") boolean enabled,
            @Value("${lightbox.demo.pool.size:2}") int targetSize,
            @Value("${lightbox.demo.pool.idle-minutes:720}") int idleMinutes) {
        this.demoConfigMapper = demoConfigMapper;
        this.demoReleaseMapper = demoReleaseMapper;
        this.demoSessionMapper = demoSessionMapper;
        this.userMapper = userMapper;
        this.operationLogMapper = operationLogMapper;
        this.workspaceCloner = workspaceCloner;
        this.workspaceResetter = workspaceResetter;
        this.baselineCodec = baselineCodec;
        this.snapshotCodec = snapshotCodec;
        this.dataCleaner = dataCleaner;
        this.resourceCleaner = resourceCleaner;
        this.resources = resources;
        this.snapshotAssembler = snapshotAssembler;
        this.passwordEncoder = passwordEncoder;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
        this.targetSize = Math.max(0, targetSize);
        this.idleMinutes = Math.max(30, idleMinutes);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public int targetSize() {
        return targetSize;
    }

    /** True while the published release has no warm workspace left to hand out. */
    public boolean isWarmingUp() {
        if (!enabled) {
            return false;
        }
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null || !Boolean.TRUE.equals(config.getEnabled()) || config.getPublishedReleaseId() == null) {
            return false;
        }
        return demoSessionMapper.countReady(config.getPublishedReleaseId(), LocalDateTime.now()) == 0;
    }

    public DemoPoolStatusResponse status() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        Long releaseId = config == null ? null : config.getPublishedReleaseId();
        long ready = releaseId == null ? 0 : demoSessionMapper.countReady(releaseId, LocalDateTime.now());
        long preparing = demoSessionMapper.selectCount(new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, PREPARING));
        return new DemoPoolStatusResponse(enabled, targetSize, ready, preparing, warming.get(), releaseId);
    }

    /** Warms after the current transaction commits, so the claim is visible to the worker. */
    public void warmAfterCommit() {
        if (!enabled) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    ensureWarmAsync();
                }
            });
            return;
        }
        ensureWarmAsync();
    }

    public void ensureWarmAsync() {
        if (!enabled || targetSize == 0) {
            return;
        }
        if (!warming.compareAndSet(false, true)) {
            return;
        }
        submitFill();
    }

    /** Hands a workspace back to the pool once a visitor has left it. */
    public void scheduleRecycle(String sessionId) {
        submit(RECYCLE_PRIORITY, () -> recycle(sessionId));
    }

    /**
     * Creates a preview workspace for the admin who exchanged a preview code.
     * The session row exists immediately so the caller can poll it; the clone
     * itself runs on the pool worker, because a template clone takes minutes and
     * must not hold an HTTP request open.
     */
    public DemoPreviewSessionResponse schedulePreview(String clientIp) {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null || config.getTemplateUserId() == null) {
            throw new BusinessException(ResultCode.CONFLICT, "Demo template workspace has not been created");
        }
        LocalDateTime now = LocalDateTime.now();
        int ttlMinutes = Math.min(config.getSessionTtlMinutes(), 30);
        LocalDateTime expiresAt = now.plusMinutes(ttlMinutes);
        String sessionId = UUID.randomUUID().toString();
        UserEntity user = createSessionUser(sessionId, expiresAt, now);

        DemoSessionEntity session = new DemoSessionEntity();
        session.setId(sessionId);
        session.setUserId(user.getId());
        session.setType(PREVIEW);
        session.setStatus(PREPARING);
        session.setCapabilitiesJson(config.getCapabilitiesJson());
        session.setAiQuota(config.getSessionAiQuota());
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        session.setIpHash(clientIp == null || clientIp.isBlank() ? null : snapshotCodec.checksum(clientIp));
        demoSessionMapper.insert(session);

        submit(PREVIEW_PRIORITY, () -> preparePreview(sessionId));
        return DemoPreviewSessionResponse.preparing(sessionId, expiresAt);
    }

    /** Clones the current template into a queued preview session. */
    private void preparePreview(String sessionId) {
        DemoSessionEntity session = demoSessionMapper.selectById(sessionId);
        if (session == null || !PREPARING.equals(session.getStatus())) {
            return;
        }
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null || config.getTemplateUserId() == null) {
            discard(sessionId);
            return;
        }
        try {
            DemoWorkspaceSnapshot snapshot = snapshotAssembler.capture(config.getTemplateUserId());
            DemoCloneResult cloneResult = workspaceCloner.clone(snapshot, session.getUserId());
            session.setStatus(ACTIVE);
            session.setPreparedAt(LocalDateTime.now());
            session.setLastSeenAt(LocalDateTime.now());
            session.setDefaultNoteId(resolveDefaultNoteId(config.getDefaultNoteKey(), cloneResult.noteIds()));
            demoSessionMapper.updateById(session);
            log.info("Demo preview workspace {} is ready", sessionId);
        } catch (RuntimeException ex) {
            log.warn("Demo preview clone failed, discarding {}", sessionId, ex);
            discard(sessionId);
        }
    }

    private void submit(int priority, Runnable body) {
        try {
            worker.execute(new PoolTask(priority, body));
        } catch (RuntimeException ex) {
            log.warn("Unable to queue a Demo workspace task", ex);
        }
    }

    private void submitFill() {
        try {
            worker.execute(new PoolTask(FILL_PRIORITY, this::fillStep));
        } catch (RuntimeException ex) {
            warming.set(false);
            log.warn("Unable to queue Demo workspace warm-up", ex);
        }
    }

    /**
     * Each fill adds at most one workspace and re-queues itself, so a recycle that
     * arrives during a long clone only waits for that clone, not for the whole
     * fill loop.
     */
    private void fillStep() {
        boolean more;
        try {
            more = fillNext();
        } catch (RuntimeException ex) {
            log.warn("Demo workspace warm-up failed", ex);
            more = false;
        }
        if (more) {
            submitFill();
        } else {
            warming.set(false);
        }
    }

    /** Deletes stale warm workspaces and removes sessions that never got a claim. */
    public int cleanupStale() {
        LocalDateTime now = LocalDateTime.now();
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        Long releaseId = config == null ? null : config.getPublishedReleaseId();

        LambdaQueryWrapper<DemoSessionEntity> ready = new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, READY)
                .and(w -> {
                    w.le(DemoSessionEntity::getExpiresAt, now)
                            .or()
                            .isNull(DemoSessionEntity::getReleaseId);
                    if (releaseId != null) {
                        w.or().ne(DemoSessionEntity::getReleaseId, releaseId);
                    }
                })
                .orderByAsc(DemoSessionEntity::getCreatedAt)
                .last("LIMIT 50");

        int discarded = 0;
        for (DemoSessionEntity session : demoSessionMapper.selectList(ready)) {
            if (demoSessionMapper.claimReadyForCleanup(session.getId()) == 0) {
                continue;
            }
            discard(session.getId());
            discarded++;
        }
        var stuck = demoSessionMapper.selectList(new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, PREPARING)
                .lt(DemoSessionEntity::getCreatedAt, now.minusMinutes(STUCK_PREPARING_MINUTES))
                .orderByAsc(DemoSessionEntity::getCreatedAt)
                .last("LIMIT 50"));
        for (DemoSessionEntity session : stuck) {
            if (demoSessionMapper.claimReadyForCleanup(session.getId()) == 0) {
                continue;
            }
            discard(session.getId());
            discarded++;
        }
        // A recycle that never ran - the worker was shut down, or the row was
        // claimed while a clone held the only worker - is only reclaimed once its
        // lease lapses, so a restore that is genuinely running is never cut short.
        var abandoned = demoSessionMapper.selectList(new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, CLEANING)
                .lt(DemoSessionEntity::getCleaningUntil, now)
                .orderByAsc(DemoSessionEntity::getCreatedAt)
                .last("LIMIT 50"));
        for (DemoSessionEntity session : abandoned) {
            if (demoSessionMapper.claimForCleanup(session.getId()) == 0) {
                continue;
            }
            discard(session.getId());
            discarded++;
        }
        discarded += trimSurplus(releaseId, now);
        if (discarded > 0) {
            ensureWarmAsync();
        }
        return discarded;
    }

    /**
     * A recycle that finishes while a clone is running leaves the pool above its
     * target. Each extra workspace is a full copy of the template, so keep only
     * the newest {@code targetSize} and give the disk back.
     */
    private int trimSurplus(Long releaseId, LocalDateTime now) {
        if (releaseId == null) {
            return 0;
        }
        int excess = (int) Math.max(0, demoSessionMapper.countReady(releaseId, now) - targetSize);
        int discarded = 0;
        for (int i = 0; i < excess; i++) {
            DemoSessionEntity oldest = demoSessionMapper
                    .selectList(new LambdaQueryWrapper<DemoSessionEntity>()
                            .eq(DemoSessionEntity::getStatus, READY)
                            .eq(DemoSessionEntity::getReleaseId, releaseId)
                            .gt(DemoSessionEntity::getExpiresAt, now)
                            .orderByAsc(DemoSessionEntity::getCreatedAt)
                            .last("LIMIT 1"))
                    .stream()
                    .findFirst()
                    .orElse(null);
            if (oldest == null || demoSessionMapper.claimReadyForCleanup(oldest.getId()) == 0) {
                break;
            }
            discard(oldest.getId());
            discarded++;
        }
        return discarded;
    }

    private boolean fillNext() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null || !Boolean.TRUE.equals(config.getEnabled()) || config.getPublishedReleaseId() == null) {
            return false;
        }
        if (demoSessionMapper.countReady(config.getPublishedReleaseId(), LocalDateTime.now()) >= targetSize) {
            return false;
        }
        return fillOne(config);
    }

    private boolean fillOne(DemoConfigEntity config) {
        DemoReleaseEntity release = demoReleaseMapper.selectById(config.getPublishedReleaseId());
        if (release == null) {
            log.warn("Demo release {} is missing, cannot warm the pool", config.getPublishedReleaseId());
            return false;
        }
        snapshotCodec.verify(release.getSnapshotJson(), release.getChecksum());
        DemoWorkspaceSnapshot snapshot = snapshotCodec.read(release.getSnapshotJson());

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plusMinutes(idleMinutes);
        String sessionId = UUID.randomUUID().toString();
        UserEntity user = createSessionUser(sessionId, expiresAt, now);

        DemoSessionEntity session = new DemoSessionEntity();
        session.setId(sessionId);
        session.setReleaseId(release.getId());
        session.setUserId(user.getId());
        session.setType(PUBLIC);
        session.setStatus(PREPARING);
        session.setCapabilitiesJson(config.getCapabilitiesJson());
        session.setAiQuota(config.getSessionAiQuota());
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        session.setPreparedAt(now);
        demoSessionMapper.insert(session);

        try {
            DemoResources.PreparedWorkspace prepared = resources.prepareWorkspace(snapshot, user.getId(), false);
            DemoCloneResult cloneResult = workspaceCloner.clonePrepared(prepared.snapshot(), user.getId());
            DemoWorkspaceBaseline baseline = new DemoWorkspaceBaseline(
                    mergePageIds(cloneResult), cloneResult.tagIds(), prepared.imageReplacements());

            session.setStatus(READY);
            session.setBaselineJson(baselineCodec.write(baseline));
            session.setDefaultNoteId(resolveDefaultNoteId(config.getDefaultNoteKey(), cloneResult.noteIds()));
            session.setLastSeenAt(LocalDateTime.now());
            demoSessionMapper.updateById(session);
            log.info("Demo workspace {} is ready (release {})", sessionId, release.getId());
            return true;
        } catch (RuntimeException ex) {
            log.warn("Demo workspace clone failed, discarding {}", sessionId, ex);
            discard(sessionId);
            return false;
        }
    }

    private void recycle(String sessionId) {
        try {
            DemoSessionEntity session = demoSessionMapper.selectById(sessionId);
            if (session == null) {
                return;
            }
            if (!enabled
                    || !PUBLIC.equals(session.getType())
                    || session.getReleaseId() == null
                    || session.getPreparedAt() == null) {
                discard(sessionId);
                return;
            }
            DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
            if (config == null
                    || config.getPublishedReleaseId() == null
                    || !config.getPublishedReleaseId().equals(session.getReleaseId())) {
                discard(sessionId);
                return;
            }
            DemoReleaseEntity release = demoReleaseMapper.selectById(session.getReleaseId());
            if (release == null) {
                discard(sessionId);
                return;
            }
            snapshotCodec.verify(release.getSnapshotJson(), release.getChecksum());
            DemoWorkspaceSnapshot snapshot = snapshotCodec.read(release.getSnapshotJson());
            DemoWorkspaceBaseline baseline = baselineCodec.read(session.getBaselineJson());
            if (baseline == null) {
                discard(sessionId);
                return;
            }

            int touched;
            try {
                touched = workspaceResetter.restore(
                        session.getUserId(), snapshot, baseline, session.getPreparedAt());
            } catch (RuntimeException ex) {
                log.warn("Demo workspace restore failed, discarding {}", sessionId, ex);
                discard(sessionId);
                return;
            }
            resources.queueSessionUploads(session.getUserId());
            resourceCleaner.cleanupWorkspace(session.getUserId());
            rotate(session, config);
            resourceCleaner.cleanup(new DemoCleanupTarget(sessionId, session.getUserId()));
            log.info("Demo workspace recycled, sessionId={} touchedPages={}", sessionId, touched);
        } catch (RuntimeException ex) {
            log.warn("Demo workspace recycle failed for {}", sessionId, ex);
            discard(sessionId);
        }
    }

    /**
     * A reused workspace gets a new session id: the previous visitor's token
     * names the old row, so it stops resolving as soon as the row is replaced.
     */
    private void rotate(DemoSessionEntity previous, DemoConfigEntity config) {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plusMinutes(idleMinutes);
        transactionTemplate.executeWithoutResult(status -> {
            // The sweep may have reclaimed this row while the restore ran; handing
            // out a workspace whose data was just deleted would be worse than
            // dropping it.
            DemoSessionEntity current = demoSessionMapper.selectById(previous.getId());
            if (current == null || !CLEANING.equals(current.getStatus())) {
                status.setRollbackOnly();
                return;
            }
            DemoSessionEntity fresh = new DemoSessionEntity();
            fresh.setId(UUID.randomUUID().toString());
            fresh.setReleaseId(previous.getReleaseId());
            fresh.setUserId(previous.getUserId());
            fresh.setType(PUBLIC);
            fresh.setStatus(READY);
            fresh.setCapabilitiesJson(config.getCapabilitiesJson());
            fresh.setAiQuota(config.getSessionAiQuota());
            fresh.setCreatedAt(now);
            fresh.setLastSeenAt(now);
            fresh.setExpiresAt(expiresAt);
            fresh.setBaselineJson(previous.getBaselineJson());
            fresh.setDefaultNoteId(previous.getDefaultNoteId());
            fresh.setPreparedAt(previous.getPreparedAt());
            demoSessionMapper.deleteById(previous.getId());
            demoSessionMapper.insert(fresh);

            UserEntity user = userMapper.selectById(previous.getUserId());
            if (user != null) {
                user.setExpiresAt(expiresAt);
                userMapper.updateById(user);
            }
            operationLogMapper.delete(new LambdaQueryWrapper<OperationLogEntity>()
                    .eq(OperationLogEntity::getDemoSessionId, previous.getId()));
        });
    }

    private void discard(String sessionId) {
        try {
            DemoCleanupTarget target = dataCleaner.deleteSession(sessionId);
            resourceCleaner.cleanup(target);
        } catch (RuntimeException ex) {
            log.warn("Unable to discard Demo workspace {}", sessionId, ex);
        }
    }

    private UserEntity createSessionUser(String sessionId, LocalDateTime expiresAt, LocalDateTime now) {
        String suffix = sessionId.replace("-", "");
        UserEntity user = new UserEntity();
        user.setUsername("demo_" + suffix.substring(0, 20));
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setEmail(suffix + "@demo.internal");
        user.setRole(UserRole.DEMO.name());
        user.setAccountType(UserAccountType.DEMO_SESSION.name());
        user.setStatus(UserStatus.ACTIVE.name());
        user.setExpiresAt(expiresAt);
        user.setCreatedAt(now);
        userMapper.insert(user);
        return user;
    }

    private Map<String, Long> mergePageIds(DemoCloneResult cloneResult) {
        Map<String, Long> ids = new LinkedHashMap<>(cloneResult.folderIds());
        ids.putAll(cloneResult.noteIds());
        return Map.copyOf(ids);
    }

    private Long resolveDefaultNoteId(String defaultNoteKey, Map<String, Long> noteIds) {
        if (defaultNoteKey == null || defaultNoteKey.isBlank() || noteIds == null || noteIds.isEmpty()) {
            return null;
        }
        return noteIds.get(defaultNoteKey);
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }

    /** Orders same-priority work FIFO so a fill cannot starve itself. */
    private final class PoolTask implements Runnable, Comparable<PoolTask> {

        private final int priority;
        private final long sequence;
        private final Runnable body;

        private PoolTask(int priority, Runnable body) {
            this.priority = priority;
            this.sequence = taskSequence.incrementAndGet();
            this.body = body;
        }

        @Override
        public void run() {
            body.run();
        }

        @Override
        public int compareTo(PoolTask other) {
            int byPriority = Integer.compare(priority, other.priority);
            return byPriority != 0 ? byPriority : Long.compare(sequence, other.sequence);
        }
    }
}
