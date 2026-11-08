package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.entity.DemoSessionEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.LoginUser;
import java.time.LocalDateTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
class DemoAccessPolicyTest {

    @Mock
    private DemoSessionMapper demoSessionMapper;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void normalUserShouldNotBeTreatedAsIsolatedWorkspace() {
        authenticate("NORMAL", AuthTokenType.USER, null);
        DemoAccessPolicy policy = new DemoAccessPolicy(demoSessionMapper, new ObjectMapper());

        assertThat(policy.isIsolatedWorkspace()).isFalse();
        policy.require(DemoCapability.NOTE_EDIT);
    }

    @Test
    void templateWorkspaceShouldSkipSessionCapabilities() {
        authenticate("DEMO_TEMPLATE", AuthTokenType.TEMPLATE, null);
        DemoAccessPolicy policy = new DemoAccessPolicy(demoSessionMapper, new ObjectMapper());

        assertThat(policy.isIsolatedWorkspace()).isTrue();
        policy.require(DemoCapability.NOTE_DELETE);
    }

    @Test
    void demoSessionShouldRejectDisabledCapability() {
        authenticate("DEMO_SESSION", AuthTokenType.DEMO, "session-1");
        DemoSessionEntity session = activeSession("{\"NOTE_EDIT\":true,\"NOTE_DELETE\":false}");
        when(demoSessionMapper.selectById("session-1")).thenReturn(session);
        DemoAccessPolicy policy = new DemoAccessPolicy(demoSessionMapper, new ObjectMapper());

        policy.require(DemoCapability.NOTE_EDIT);
        assertThatThrownBy(() -> policy.require(DemoCapability.NOTE_DELETE))
                .isInstanceOf(BusinessException.class)
                .hasMessage("This action is disabled in the Demo");
    }

    @Test
    void demoSessionShouldRejectExpiredSession() {
        authenticate("DEMO_SESSION", AuthTokenType.DEMO, "session-1");
        DemoSessionEntity session = activeSession("{\"NOTE_EDIT\":true}");
        session.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        when(demoSessionMapper.selectById("session-1")).thenReturn(session);
        DemoAccessPolicy policy = new DemoAccessPolicy(demoSessionMapper, new ObjectMapper());

        assertThatThrownBy(() -> policy.require(DemoCapability.NOTE_EDIT))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Demo session has expired");
    }

    @Test
    void demoWriteShouldReuseTheSessionTheFilterAlreadyLoaded() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        authenticate("DEMO_SESSION", AuthTokenType.DEMO, "session-1");
        DemoSessionRequestScope.remember(activeSession("{\"NOTE_EDIT\":true}"));
        DemoAccessPolicy policy = new DemoAccessPolicy(demoSessionMapper, new ObjectMapper());

        policy.require(DemoCapability.NOTE_EDIT);

        verifyNoInteractions(demoSessionMapper);
    }

    private void authenticate(String accountType, AuthTokenType tokenType, String sessionId) {
        UserEntity user = new UserEntity();
        user.setId(10L);
        user.setUsername("user");
        user.setPassword("password");
        user.setRole("USER");
        user.setAccountType(accountType);
        user.setStatus("ACTIVE");
        LoginUser loginUser = new LoginUser(user).withTokenContext(tokenType, 10L, sessionId);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    private DemoSessionEntity activeSession(String capabilitiesJson) {
        DemoSessionEntity session = new DemoSessionEntity();
        session.setId("session-1");
        session.setUserId(10L);
        session.setStatus("ACTIVE");
        session.setCapabilitiesJson(capabilitiesJson);
        session.setExpiresAt(LocalDateTime.now().plusMinutes(10));
        return session;
    }
}
