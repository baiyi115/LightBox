package com.natsu.lightbox.service.demo;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.ResultCode;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoConfigEntity;
import com.natsu.lightbox.entity.DemoReleaseEntity;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoConfigMapper;
import com.natsu.lightbox.mapper.DemoReleaseMapper;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.mapper.UserMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.security.UserRole;
import com.natsu.lightbox.security.UserStatus;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DemoSessionService {

    private static final long CONFIG_ID = 1L;
    private static final String ACTIVE = "ACTIVE";
    private static final TypeReference<Map<String, Boolean>> CAPABILITIES_TYPE = new TypeReference<>() {};

    private final DemoConfigMapper demoConfigMapper;
    private final DemoReleaseMapper demoReleaseMapper;
    private final DemoSessionMapper demoSessionMapper;
    private final UserMapper userMapper;
    private final DemoWorkspaceCloner workspaceCloner;
    private final DemoWorkspacePoolService poolService;
    private final DemoSnapshotCodec snapshotCodec;
    private final ObjectMapper objectMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;

    public DemoSessionService(
            DemoConfigMapper demoConfigMapper,
            DemoReleaseMapper demoReleaseMapper,
            DemoSessionMapper demoSessionMapper,
            UserMapper userMapper,
            DemoWorkspaceCloner workspaceCloner,
            DemoWorkspacePoolService poolService,
            DemoSnapshotCodec snapshotCodec,
            ObjectMapper objectMapper,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider) {
        this.demoConfigMapper = demoConfigMapper;
        this.demoReleaseMapper = demoReleaseMapper;
        this.demoSessionMapper = demoSessionMapper;
        this.userMapper = userMapper;
        this.workspaceCloner = workspaceCloner;
        this.poolService = poolService;
        this.snapshotCodec = snapshotCodec;
        this.objectMapper = objectMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    @Transactional(rollbackFor = Exception.class)
    public DemoSessionResponse createPublicSession(String clientIp) {
        DemoConfigEntity config = requireAvailableConfig();
        LocalDateTime now = LocalDateTime.now();
        long activeSessions = demoSessionMapper.selectCount(new LambdaQueryWrapper<DemoSessionEntity>()
                .eq(DemoSessionEntity::getStatus, ACTIVE)
                .gt(DemoSessionEntity::getExpiresAt, now));
        if (activeSessions >= config.getMaxActiveSessions()) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Demo is currently at capacity");
        }

        if (poolService.isEnabled()) {
            DemoSessionEntity ready = demoSessionMapper.claimReady(config.getPublishedReleaseId(), now);
            if (ready == null) {
                // This transaction rolls back, so an afterCommit hook would never run.
                poolService.ensureWarmAsync();
                throw new BusinessException(
                        ResultCode.SERVICE_UNAVAILABLE, "演示环境正在准备中，请稍后再试");
            }
            return activateReady(ready, config, now, clientIp);
        }

        DemoReleaseEntity release = demoReleaseMapper.selectById(config.getPublishedReleaseId());
        if (release == null) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Demo is unavailable");
        }
        snapshotCodec.verify(release.getSnapshotJson(), release.getChecksum());
        DemoWorkspaceSnapshot snapshot = snapshotCodec.read(release.getSnapshotJson());
        return createSession(
                config, release.getId(), snapshot, "PUBLIC", config.getSessionTtlMinutes(), null, clientIp);
    }

    private DemoSessionResponse activateReady(
            DemoSessionEntity session, DemoConfigEntity config, LocalDateTime now, String clientIp) {
        UserEntity user = userMapper.selectById(session.getUserId());
        if (user == null) {
            throw new IllegalStateException("Demo session user is missing");
        }
        int ttlMinutes = config.getSessionTtlMinutes();
        LocalDateTime expiresAt = now.plusMinutes(ttlMinutes);
        user.setExpiresAt(expiresAt);
        userMapper.updateById(user);

        session.setStatus(ACTIVE);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        session.setCapabilitiesJson(config.getCapabilitiesJson());
        session.setAiQuota(config.getSessionAiQuota());
        session.setIpHash(clientIp == null || clientIp.isBlank() ? null : snapshotCodec.checksum(clientIp));
        demoSessionMapper.updateById(session);

        String token = jwtTokenProvider.generateToken(
                new LoginUser(user),
                AuthTokenType.DEMO,
                Duration.ofMinutes(ttlMinutes),
                user.getId(),
                session.getId());
        // Refill behind the visitor instead of making the next one wait for a clone.
        poolService.warmAfterCommit();
        return new DemoSessionResponse(
                session.getId(),
                token,
                "Bearer",
                expiresAt,
                session.getDefaultNoteId(),
                config.getSessionAiQuota(),
                readCapabilities(config.getCapabilitiesJson()));
    }

    /**
     * Token for a finished preview workspace. The uid claim names the admin who
     * exchanged the preview code, so the preview's writes are attributed to them
     * while the workspace itself belongs to the session user.
     */
    public DemoSessionResponse issuePreviewToken(DemoSessionEntity session, Long actorUserId) {
        UserEntity user = userMapper.selectById(session.getUserId());
        if (user == null) {
            throw new IllegalStateException("Demo preview user is missing");
        }
        Duration ttl = Duration.between(LocalDateTime.now(), session.getExpiresAt());
        if (ttl.isZero() || ttl.isNegative()) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "Preview session has expired");
        }
        String token = jwtTokenProvider.generateToken(
                new LoginUser(user),
                AuthTokenType.DEMO,
                ttl,
                actorUserId == null ? user.getId() : actorUserId,
                session.getId());
        return new DemoSessionResponse(
                session.getId(),
                token,
                "Bearer",
                session.getExpiresAt(),
                session.getDefaultNoteId(),
                session.getAiQuota(),
                readCapabilities(session.getCapabilitiesJson()));
    }

    private DemoSessionResponse createSession(
            DemoConfigEntity config,
            Long releaseId,
            DemoWorkspaceSnapshot snapshot,
            String type,
            int ttlMinutes,
            Long actorUserId,
            String clientIp) {
        LocalDateTime now = LocalDateTime.now();
        String sessionId = UUID.randomUUID().toString();
        LocalDateTime expiresAt = now.plusMinutes(ttlMinutes);
        UserEntity user = createSessionUser(sessionId, expiresAt, now);
        DemoCloneResult cloneResult = workspaceCloner.clone(snapshot, user.getId());

        DemoSessionEntity session = new DemoSessionEntity();
        session.setId(sessionId);
        session.setReleaseId(releaseId);
        session.setUserId(user.getId());
        session.setType(type);
        session.setStatus(ACTIVE);
        session.setCapabilitiesJson(config.getCapabilitiesJson());
        session.setAiQuota(config.getSessionAiQuota());
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        session.setPreparedAt(now);
        session.setDefaultNoteId(resolveDefaultNoteId(config.getDefaultNoteKey(), cloneResult.noteIds()));
        session.setIpHash(clientIp == null || clientIp.isBlank() ? null : snapshotCodec.checksum(clientIp));
        demoSessionMapper.insert(session);

        Duration ttl = Duration.ofMinutes(ttlMinutes);
        String token = jwtTokenProvider.generateToken(
                new LoginUser(user),
                AuthTokenType.DEMO,
                ttl,
                actorUserId == null ? user.getId() : actorUserId,
                sessionId);
        return new DemoSessionResponse(
                sessionId,
                token,
                "Bearer",
                expiresAt,
                session.getDefaultNoteId(),
                config.getSessionAiQuota(),
                readCapabilities(config.getCapabilitiesJson()));
    }

    private DemoConfigEntity requireAvailableConfig() {
        DemoConfigEntity config = demoConfigMapper.selectById(CONFIG_ID);
        if (config == null || !Boolean.TRUE.equals(config.getEnabled()) || config.getPublishedReleaseId() == null) {
            throw new BusinessException(ResultCode.SERVICE_UNAVAILABLE, "Demo is unavailable");
        }
        return config;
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

    private Long resolveDefaultNoteId(String defaultNoteKey, Map<String, Long> noteIds) {
        if (defaultNoteKey == null || defaultNoteKey.isBlank() || noteIds == null || noteIds.isEmpty()) {
            return null;
        }
        return noteIds.get(defaultNoteKey);
    }

    private Map<String, Boolean> readCapabilities(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, CAPABILITIES_TYPE);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid Demo capabilities", ex);
        }
    }
}
