package com.natsu.lightbox.common.aop;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.entity.OperationLogEntity;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.mapper.OperationLogMapper;
import com.natsu.lightbox.security.AuthTokenType;
import com.natsu.lightbox.security.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@ExtendWith(MockitoExtension.class)
class OperationLogAspectTest {

    @Mock
    private OperationLogMapper operationLogMapper;
    @Mock
    private ProceedingJoinPoint joinPoint;

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    void aroundShouldPersistOperationLog() throws Throwable {
        OperationLogAspect aspect = new OperationLogAspect(operationLogMapper,
            new com.natsu.lightbox.common.ClientIpResolver(new com.natsu.lightbox.security.ClientIpProperties()));
        OperationLog operationLog = DummyHandler.class.getMethod("handle").getAnnotation(OperationLog.class);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/api/notes");
        request.setMethod("POST");
        request.setRemoteAddr("127.0.0.1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user)
            .withTokenContext(AuthTokenType.DEMO, 7L, "demo-session-id");
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));

        when(joinPoint.proceed()).thenReturn(null);

        aspect.around(joinPoint, operationLog);

        ArgumentCaptor<OperationLogEntity> captor = ArgumentCaptor.forClass(OperationLogEntity.class);
        verify(operationLogMapper).insert(captor.capture());
        OperationLogEntity entity = captor.getValue();
        org.assertj.core.api.Assertions.assertThat(entity.getUserId()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(entity.getActorUserId()).isEqualTo(7L);
        org.assertj.core.api.Assertions.assertThat(entity.getSubjectUserId()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(entity.getDemoSessionId()).isEqualTo("demo-session-id");
        org.assertj.core.api.Assertions.assertThat(entity.getModule()).isEqualTo("NOTE");
        org.assertj.core.api.Assertions.assertThat(entity.getRequestUri()).isEqualTo("/api/notes");
        org.assertj.core.api.Assertions.assertThat(entity.getRequestMethod()).isEqualTo("POST");
    }

    static class DummyHandler {

        @OperationLog(module = "NOTE", operationType = "CREATE", description = "Create note")
        public void handle() {
        }
    }
}

