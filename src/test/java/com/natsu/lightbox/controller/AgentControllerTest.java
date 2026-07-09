package com.natsu.lightbox.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class AgentControllerTest {

    @Mock
    private AgentService agentService;
    @Mock
    private AiClient aiClient;

    private AgentController controller;

    @BeforeEach
    void setUp() {
        controller = new AgentController(agentService, aiClient, new ObjectMapper(), Runnable::run);

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void chatShouldUseAuthenticatedUserAndPropagateSecurityContext() {
        doAnswer(invocation -> {
            Assertions.assertThat(SecurityUtils.getCurrentUserId()).isEqualTo(1L);
            return null;
        }).when(agentService).execute(eq(1L), eq("summarize notes"), eq("session-1"), eq(100L), any());

        controller.chat(new AgentController.AgentChatRequest("summarize notes", "session-1", 100L));

        verify(agentService).execute(eq(1L), eq("summarize notes"), eq("session-1"), eq(100L), any());
        Assertions.assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void approveActionShouldUseAuthenticatedUser() {
        AgentActionApproveResponse expected = AgentActionApproveResponse.builder()
            .actionId("action-1")
            .type("update_note")
            .noteId(100L)
            .build();
        when(agentService.approveAction(1L, "action-1")).thenReturn(expected);

        var response = controller.approveAction("action-1");

        verify(agentService).approveAction(1L, "action-1");
        Assertions.assertThat(response.getData()).isSameAs(expected);
    }

    @Test
    void rejectActionShouldUseAuthenticatedUser() {
        controller.rejectAction("action-1");

        verify(agentService).rejectAction(1L, "action-1");
    }

    @Test
    void keyAgentEndpointsShouldBeAudited() throws NoSuchMethodException {
        assertOperationLog("chat", new Class<?>[] {AgentController.AgentChatRequest.class},
            "AGENT", "CHAT", "Agent chat");
        assertOperationLog("operate", new Class<?>[] {AgentController.AiOperateRequest.class},
            "AI", "OPERATE_TEXT", "AI text operation");
        assertOperationLog("approveAction", new Class<?>[] {String.class},
            "AGENT", "APPROVE_ACTION", "Approve agent action");
        assertOperationLog("rejectAction", new Class<?>[] {String.class},
            "AGENT", "REJECT_ACTION", "Reject agent action");
    }

    private void assertOperationLog(String methodName,
                                    Class<?>[] parameterTypes,
                                    String module,
                                    String operationType,
                                    String description) throws NoSuchMethodException {
        OperationLog operationLog = AgentController.class
            .getMethod(methodName, parameterTypes)
            .getAnnotation(OperationLog.class);

        Assertions.assertThat(operationLog).isNotNull();
        Assertions.assertThat(operationLog.module()).isEqualTo(module);
        Assertions.assertThat(operationLog.operationType()).isEqualTo(operationType);
        Assertions.assertThat(operationLog.description()).isEqualTo(description);
    }
}
