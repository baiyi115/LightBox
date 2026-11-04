package com.natsu.lightbox.controller;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.aop.OperationLog;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.security.SecurityUtils;
import com.natsu.lightbox.service.agent.AgentRunService;
import com.natsu.lightbox.service.agent.AgentService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.UserAiQuotaService;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.AgentRunEventResponse;
import com.natsu.lightbox.vo.AgentRunResponse;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class AgentControllerTest {

    @Mock
    private AgentService agentService;

    @Mock
    private AgentRunService agentRunService;

    @Mock
    private AiClient aiClient;

    @Mock
    private UserAiQuotaService userAiQuotaService;

    private AgentController controller;

    @BeforeEach
    void setUp() {
        controller = new AgentController(
                agentService, agentRunService, aiClient, new ObjectMapper(), Runnable::run, userAiQuotaService);

        UserEntity user = new UserEntity();
        user.setId(1L);
        user.setUsername("natsu");
        user.setPassword("pwd");
        LoginUser loginUser = new LoginUser(user);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void chatShouldUseAuthenticatedUserAndPropagateSecurityContext() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        doAnswer(invocation -> {
                    Assertions.assertThat(SecurityUtils.getCurrentUserId()).isEqualTo(1L);
                    return null;
                })
                .when(agentService)
                .execute(eq(1L), eq("summarize notes"), eq(9L), eq("session-1"), eq(100L), any(), any(), any());

        controller.chat(new AgentController.AgentChatRequest("summarize notes", 9L, "session-1", 100L, null, null));

        verify(agentService)
                .execute(eq(1L), eq("summarize notes"), eq(9L), eq("session-1"), eq(100L), any(), any(), any());
        Assertions.assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isSameAs(authentication);
    }

    @Test
    void chatShouldMapRetryFlagToRetryRequest() {
        doAnswer(invocation -> null)
                .when(agentService)
                .execute(eq(1L), eq("again"), eq(9L), eq("session-1"), eq(null), any(), any(), any());

        controller.chat(new AgentController.AgentChatRequest("again", 9L, "session-1", null, true, 42L));

        ArgumentCaptor<AgentService.RetryRequest> retry = ArgumentCaptor.forClass(AgentService.RetryRequest.class);
        verify(agentService)
                .execute(eq(1L), eq("again"), eq(9L), eq("session-1"), eq(null), retry.capture(), any(), any());
        Assertions.assertThat(retry.getValue().assistantMessageId()).isEqualTo(42L);
    }

    @Test
    void chatShouldCompleteSseNormallyWithErrorEventWhenAgentFails() throws Exception {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        doThrow(new IllegalStateException("upstream unavailable"))
                .when(agentService)
                .execute(eq(1L), eq("summarize notes"), eq(null), eq(null), eq(null), any(), any(), any());
        var mockMvc = MockMvcBuilders.standaloneSetup(controller)
                // Mirror Boot's production converters: the plain standalone default writes
                // SSE strings as ISO-8859-1, which turns Chinese into literal '?' bytes.
                .setMessageConverters(
                        new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(
                                new ObjectMapper()),
                        new org.springframework.http.converter.StringHttpMessageConverter(
                                java.nio.charset.StandardCharsets.UTF_8))
                .defaultResponseCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8)
                .build();

        MvcResult stream = mockMvc.perform(post("/api/agent/chat")
                        .contentType("application/json")
                        .accept("text/event-stream")
                        .content("{\"query\":\"summarize notes\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/event-stream"))
                .andExpect(content().string(containsString("event:error")))
                .andExpect(content().string(containsString("Agent 请求失败")));
        Assertions.assertThat(SecurityContextHolder.getContext().getAuthentication())
                .isSameAs(authentication);
    }

    @Test
    void operateShouldStreamModelDeltasThenTheFinalResult() throws Exception {
        when(aiClient.transformTextStream(any(), any(), any())).thenAnswer(invocation -> {
            java.util.function.Consumer<String> onChunk = invocation.getArgument(2);
            onChunk.accept("改写后的");
            onChunk.accept("文本");
            return "改写后的文本";
        });
        var mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setMessageConverters(
                        new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(
                                new ObjectMapper()),
                        new org.springframework.http.converter.StringHttpMessageConverter(
                                java.nio.charset.StandardCharsets.UTF_8))
                .defaultResponseCharacterEncoding(java.nio.charset.StandardCharsets.UTF_8)
                .build();

        MvcResult stream = mockMvc.perform(post("/api/agent/operate")
                        .contentType("application/json")
                        .accept("text/event-stream")
                        .content("{\"operation\":\"rewrite\",\"text\":\"draft\"}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(stream))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:answer_delta")))
                .andExpect(content().string(containsString("event:result")))
                .andExpect(content().string(containsString("改写后的文本")));
        verify(userAiQuotaService).consume(1L);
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
    void getRunShouldUseAuthenticatedUser() {
        AgentRunResponse expected =
                AgentRunResponse.builder().id(10L).userId(1L).status("RUNNING").build();
        when(agentRunService.getRun(1L, 10L)).thenReturn(expected);

        var response = controller.getRun(10L);

        verify(agentRunService).getRun(1L, 10L);
        Assertions.assertThat(response.getData()).isSameAs(expected);
    }

    @Test
    void getRunEventsShouldUseAuthenticatedUser() {
        List<AgentRunEventResponse> expected = List.of(AgentRunEventResponse.builder()
                .id(1L)
                .runId(10L)
                .seq(1L)
                .eventType("thinking")
                .build());
        when(agentRunService.getEventsAfter(1L, 10L, 0L)).thenReturn(expected);

        var response = controller.getRunEvents(10L, 0L);

        verify(agentRunService).getEventsAfter(1L, 10L, 0L);
        Assertions.assertThat(response.getData()).isSameAs(expected);
    }

    @Test
    void keyAgentEndpointsShouldBeAudited() throws NoSuchMethodException {
        assertOperationLog(
                "chat", new Class<?>[] {AgentController.AgentChatRequest.class}, "AGENT", "CHAT", "Agent chat");
        assertOperationLog(
                "operate",
                new Class<?>[] {AgentController.AiOperateRequest.class},
                "AI",
                "OPERATE_TEXT",
                "AI text operation");
        assertOperationLog(
                "approveAction", new Class<?>[] {String.class}, "AGENT", "APPROVE_ACTION", "Approve agent action");
        assertOperationLog(
                "rejectAction", new Class<?>[] {String.class}, "AGENT", "REJECT_ACTION", "Reject agent action");
        // Polled reads would flood operation_log without answering an audit question.
        assertNotAudited("getRun", Long.class);
        assertNotAudited("getRunEvents", Long.class, Long.class);
    }

    private void assertNotAudited(String methodName, Class<?>... parameterTypes) throws NoSuchMethodException {
        Assertions.assertThat(AgentController.class
                        .getMethod(methodName, parameterTypes)
                        .getAnnotation(OperationLog.class))
                .isNull();
    }

    private void assertOperationLog(
            String methodName, Class<?>[] parameterTypes, String module, String operationType, String description)
            throws NoSuchMethodException {
        OperationLog operationLog =
                AgentController.class.getMethod(methodName, parameterTypes).getAnnotation(OperationLog.class);

        Assertions.assertThat(operationLog).isNotNull();
        Assertions.assertThat(operationLog.module()).isEqualTo(module);
        Assertions.assertThat(operationLog.operationType()).isEqualTo(operationType);
        Assertions.assertThat(operationLog.description()).isEqualTo(description);
    }
}
