package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.natsu.lightbox.security.JwtProperties;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.UserAccountType;
import com.natsu.lightbox.vo.DemoSessionResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DemoSessionServiceTest {

    @Mock
    private DemoConfigMapper demoConfigMapper;

    @Mock
    private DemoReleaseMapper demoReleaseMapper;

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @Mock
    private UserMapper userMapper;

    @Mock
    private DemoWorkspaceCloner workspaceCloner;

    @Mock
    private DemoWorkspacePoolService poolService;

    private ObjectMapper objectMapper;
    private DemoSnapshotCodec snapshotCodec;
    private JwtTokenProvider jwtTokenProvider;
    private DemoSessionService demoSessionService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper().findAndRegisterModules();
        snapshotCodec = new DemoSnapshotCodec(objectMapper);
        JwtProperties properties = new JwtProperties();
        properties.setSecret("lightboxtestsecretkeylightboxtestsecretkey123456");
        jwtTokenProvider = new JwtTokenProvider(properties);
        demoSessionService = new DemoSessionService(
                demoConfigMapper,
                demoReleaseMapper,
                demoSessionMapper,
                userMapper,
                workspaceCloner,
                poolService,
                snapshotCodec,
                objectMapper,
                new BCryptPasswordEncoder(),
                jwtTokenProvider);
    }

    @Test
    void createPublicSessionShouldClonePublishedReleaseAndIssueDemoToken() {
        DemoWorkspaceSnapshot snapshot = emptySnapshot();
        String snapshotJson = snapshotCodec.write(snapshot);
        DemoConfigEntity config = config(true, 5L);
        DemoReleaseEntity release = release(5L, snapshotJson, snapshotCodec.checksum(snapshotJson));
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoSessionMapper.selectCount(any())).thenReturn(2L);
        when(demoReleaseMapper.selectById(5L)).thenReturn(release);
        when(userMapper.insert(any(UserEntity.class))).thenAnswer(invocation -> {
            UserEntity user = invocation.getArgument(0);
            user.setId(100L);
            return 1;
        });
        when(workspaceCloner.clone(snapshot, 100L))
                .thenReturn(new DemoCloneResult(Map.of(), Map.of(), Map.of("welcome", 200L), Map.of()));

        DemoSessionResponse response = demoSessionService.createPublicSession("127.0.0.1");

        ArgumentCaptor<UserEntity> userCaptor = ArgumentCaptor.forClass(UserEntity.class);
        verify(userMapper).insert(userCaptor.capture());
        assertThat(userCaptor.getValue().getAccountType()).isEqualTo(UserAccountType.DEMO_SESSION.name());
        ArgumentCaptor<DemoSessionEntity> sessionCaptor = ArgumentCaptor.forClass(DemoSessionEntity.class);
        verify(demoSessionMapper).insert(sessionCaptor.capture());
        assertThat(sessionCaptor.getValue().getUserId()).isEqualTo(100L);
        assertThat(sessionCaptor.getValue().getReleaseId()).isEqualTo(5L);
        assertThat(response.defaultNoteId()).isEqualTo(200L);
        JwtTokenProvider.TokenContext token = jwtTokenProvider.getTokenContext(response.accessToken());
        assertThat(token.tokenType()).isEqualTo(AuthTokenType.DEMO);
        assertThat(token.demoSessionId()).isEqualTo(response.sessionId());
    }

    @Test
    void createPublicSessionShouldRejectWhenCapacityIsExhausted() {
        DemoConfigEntity config = config(true, 5L);
        config.setMaxActiveSessions(2);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoSessionMapper.selectCount(any())).thenReturn(2L);

        assertThatThrownBy(() -> demoSessionService.createPublicSession("127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Demo is currently at capacity");
    }

    @Test
    void createPublicSessionShouldRejectTamperedRelease() {
        DemoConfigEntity config = config(true, 5L);
        DemoReleaseEntity release = release(5L, "{}", "invalid");
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoSessionMapper.selectCount(any())).thenReturn(0L);
        when(demoReleaseMapper.selectById(5L)).thenReturn(release);

        assertThatThrownBy(() -> demoSessionService.createPublicSession("127.0.0.1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Demo release checksum mismatch");
    }

    @Test
    void createPublicSessionShouldAllowMissingDefaultNoteKey() {
        DemoWorkspaceSnapshot snapshot = emptySnapshot();
        String snapshotJson = snapshotCodec.write(snapshot);
        DemoConfigEntity config = config(true, 5L);
        config.setDefaultNoteKey(null);
        DemoReleaseEntity release = release(5L, snapshotJson, snapshotCodec.checksum(snapshotJson));
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(demoSessionMapper.selectCount(any())).thenReturn(0L);
        when(demoReleaseMapper.selectById(5L)).thenReturn(release);
        when(userMapper.insert(any(UserEntity.class))).thenAnswer(invocation -> {
            UserEntity user = invocation.getArgument(0);
            user.setId(100L);
            return 1;
        });
        when(workspaceCloner.clone(snapshot, 100L))
                .thenReturn(new DemoCloneResult(Map.of(), Map.of(), Map.of("note-5", 200L), Map.of()));

        DemoSessionResponse response = demoSessionService.createPublicSession("127.0.0.1");

        assertThat(response.defaultNoteId()).isNull();
        JwtTokenProvider.TokenContext token = jwtTokenProvider.getTokenContext(response.accessToken());
        assertThat(token.tokenType()).isEqualTo(AuthTokenType.DEMO);
        assertThat(token.demoSessionId()).isEqualTo(response.sessionId());
    }

    @Test
    void issuePreviewTokenShouldAttributeTheWorkspaceToTheAdminWhoPreparedIt() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("preview-session");
        session.setUserId(100L);
        session.setType("PREVIEW");
        session.setStatus("ACTIVE");
        session.setExpiresAt(LocalDateTime.now().plusMinutes(20));
        session.setAiQuota(5);
        session.setCapabilitiesJson("{\"NOTE_EDIT\":true}");
        UserEntity user = new UserEntity();
        user.setId(100L);
        user.setUsername("demo_preview");
        when(userMapper.selectById(100L)).thenReturn(user);

        DemoSessionResponse response = demoSessionService.issuePreviewToken(session, 7L);

        JwtTokenProvider.TokenContext token = jwtTokenProvider.getTokenContext(response.accessToken());
        assertThat(token.actorUserId()).isEqualTo(7L);
        assertThat(token.tokenType()).isEqualTo(AuthTokenType.DEMO);
        assertThat(token.demoSessionId()).isEqualTo("preview-session");
        assertThat(response.capabilities()).containsEntry("NOTE_EDIT", true);
        assertThat(response.aiQuota()).isEqualTo(5);
    }

    @Test
    void issuePreviewTokenShouldRefuseAnExpiredWorkspace() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("preview-session");
        session.setUserId(100L);
        session.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        UserEntity user = new UserEntity();
        user.setId(100L);
        when(userMapper.selectById(100L)).thenReturn(user);

        assertThatThrownBy(() -> demoSessionService.issuePreviewToken(session, 7L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Preview session has expired");
    }

    @Test
    void createPublicSessionShouldClaimWarmWorkspaceWithoutCloning() {
        DemoConfigEntity config = config(true, 5L);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(poolService.isEnabled()).thenReturn(true);
        when(demoSessionMapper.selectCount(any())).thenReturn(0L);
        DemoSessionEntity ready = new DemoSessionEntity();
        ready.setId("warm-session");
        ready.setUserId(100L);
        ready.setReleaseId(5L);
        ready.setType("PUBLIC");
        ready.setStatus("READY");
        ready.setDefaultNoteId(200L);
        when(demoSessionMapper.claimReady(org.mockito.ArgumentMatchers.eq(5L), any()))
                .thenReturn(ready);
        UserEntity user = new UserEntity();
        user.setId(100L);
        user.setUsername("demo_user");
        user.setRole("DEMO");
        user.setAccountType(UserAccountType.DEMO_SESSION.name());
        user.setStatus("ACTIVE");
        when(userMapper.selectById(100L)).thenReturn(user);

        DemoSessionResponse response = demoSessionService.createPublicSession("127.0.0.1");

        assertThat(response.sessionId()).isEqualTo("warm-session");
        assertThat(response.defaultNoteId()).isEqualTo(200L);
        verify(workspaceCloner, org.mockito.Mockito.never()).clone(any(), any());
        verify(demoSessionMapper).updateById(ready);
        verify(poolService).warmAfterCommit();
        JwtTokenProvider.TokenContext token = jwtTokenProvider.getTokenContext(response.accessToken());
        assertThat(token.demoSessionId()).isEqualTo("warm-session");
    }

    @Test
    void createPublicSessionShouldReturnServiceUnavailableWhenPoolIsEmpty() {
        DemoConfigEntity config = config(true, 5L);
        when(demoConfigMapper.selectById(1L)).thenReturn(config);
        when(poolService.isEnabled()).thenReturn(true);
        when(demoSessionMapper.selectCount(any())).thenReturn(0L);
        when(demoSessionMapper.claimReady(org.mockito.ArgumentMatchers.eq(5L), any()))
                .thenReturn(null);

        assertThatThrownBy(() -> demoSessionService.createPublicSession("127.0.0.1"))
                .isInstanceOf(BusinessException.class);
        verify(poolService).ensureWarmAsync();
    }

    private DemoConfigEntity config(boolean enabled, Long releaseId) {
        DemoConfigEntity config = new DemoConfigEntity();
        config.setId(1L);
        config.setEnabled(enabled);
        config.setPublishedReleaseId(releaseId);
        config.setDefaultNoteKey("welcome");
        config.setCapabilitiesJson("{\"NOTE_EDIT\":true}");
        config.setSessionTtlMinutes(60);
        config.setMaxActiveSessions(20);
        config.setSessionAiQuota(5);
        return config;
    }

    private DemoReleaseEntity release(Long id, String snapshotJson, String checksum) {
        DemoReleaseEntity release = new DemoReleaseEntity();
        release.setId(id);
        release.setSnapshotJson(snapshotJson);
        release.setChecksum(checksum);
        release.setStatus("PUBLISHED");
        return release;
    }

    private DemoWorkspaceSnapshot emptySnapshot() {
        return new DemoWorkspaceSnapshot(
                1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
