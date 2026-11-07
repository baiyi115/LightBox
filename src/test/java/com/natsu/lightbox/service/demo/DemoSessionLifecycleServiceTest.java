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
    private DemoWorkspacePoolService poolService;

    private DemoSessionLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        lifecycleService = new DemoSessionLifecycleService(
                accessPolicy,
                demoSessionMapper,
                poolService,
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
    void closeShouldClaimAndHandTheWorkspaceBackToThePool() {
        DemoSessionEntity session = session("session-1");
        when(accessPolicy.requireActiveSession()).thenReturn(session);
        when(demoSessionMapper.claimForCleanup("session-1")).thenReturn(1);

        lifecycleService.close();

        verify(poolService).scheduleRecycle("session-1");
    }

    @Test
    void cleanupExpiredShouldRecycleSessionsClaimedByThisInstance() {
        DemoSessionEntity first = session("session-1");
        DemoSessionEntity second = session("session-2");
        when(demoSessionMapper.selectList(any())).thenReturn(List.of(first, second));
        when(demoSessionMapper.claimForCleanup("session-1")).thenReturn(1);
        when(demoSessionMapper.claimForCleanup("session-2")).thenReturn(0);

        lifecycleService.cleanupExpired();

        verify(poolService).scheduleRecycle("session-1");
        verify(poolService, never()).scheduleRecycle("session-2");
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
