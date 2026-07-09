package com.natsu.lightbox.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentService;
import com.natsu.lightbox.service.ai.AiClient;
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
        }).when(agentService).execute(eq(1L), eq("summarize notes"), eq("session-1"), any());

        controller.chat(new AgentController.AgentChatRequest("summarize notes", "session-1"));

        verify(agentService).execute(eq(1L), eq("summarize notes"), eq("session-1"), any());
        Assertions.assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
