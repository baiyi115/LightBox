package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DemoSessionLifecycleServiceTest {

    @Mock
    private DemoAccessPolicy accessPolicy;

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @Mock
    private DemoWorkspaceDataCleaner dataCleaner;

    @Mock
    private DemoWorkspaceResourceCleaner resourceCleaner;

    private DemoSessionLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        lifecycleService = new DemoSessionLifecycleService(
                accessPolicy,
                demoSessionMapper,
                dataCleaner,
                resourceCleaner,
                new com.natsu.lightbox.common.metrics.LightboxMetrics(null));
    }

    @Test
    void heartbeatShouldUpdateLastSeenForCurrentActiveSession() {
        DemoSessionEntity session = session("session-1");
        when(accessPolicy.requireActiveSession()).thenReturn(session);

        when(demoSessionMapper.touchActive(
                        org.mockito.ArgumentMatchers.eq(session.getId()), org.mockito.ArgumentMatchers.any()))
                .thenReturn(1);
        var response = lifecycleService.heartbeat();

        verify(demoSessionMapper).touchActive(session.getId(), session.getLastSeenAt());
        assertThat(response.sessionId()).isEqualTo("session-1");
        assertThat(session.getLastSeenAt()).isNotNull();
    }

    @Test
    void closeShouldClaimAndCleanCurrentSession() {
        DemoSessionEntity session = session("session-1");
        DemoCleanupTarget target = new DemoCleanupTarget("session-1", 10L);
        when(accessPolicy.requireActiveSession()).thenReturn(session);
        when(demoSessionMapper.claimForCleanup("session-1")).thenReturn(1);
        when(dataCleaner.deleteSession("session-1")).thenReturn(target);

        lifecycleService.close();

        verify(dataCleaner).deleteSession("session-1");
        verify(resourceCleaner).cleanup(target);
    }

    @Test
    void cleanupExpiredShouldOnlyCleanSessionsClaimedByThisInstance() {
        DemoSessionEntity first = session("session-1");
        DemoSessionEntity second = session("session-2");
        when(demoSessionMapper.selectList(any())).thenReturn(List.of(first, second));
        when(demoSessionMapper.claimForCleanup("session-1")).thenReturn(1);
        when(demoSessionMapper.claimForCleanup("session-2")).thenReturn(0);
        DemoCleanupTarget target = new DemoCleanupTarget("session-1", 10L);
        when(dataCleaner.deleteSession("session-1")).thenReturn(target);

        lifecycleService.cleanupExpired();

        verify(resourceCleaner).cleanup(target);
        verify(dataCleaner, never()).deleteSession("session-2");
    }

    private DemoSessionEntity session(String id) {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId(id);
        session.setUserId(10L);
        session.setStatus("ACTIVE");
        session.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        return session;
    }

    @Test
    void heartbeatLosingToCleanupMustNotResurrectSession() {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("closing");
        when(accessPolicy.requireActiveSession()).thenReturn(session);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> lifecycleService.heartbeat())
                .isInstanceOf(com.natsu.lightbox.common.exception.BusinessException.class);
        org.mockito.Mockito.verify(demoSessionMapper, org.mockito.Mockito.never())
                .updateById(org.mockito.ArgumentMatchers.any(DemoSessionEntity.class));
    }
}
