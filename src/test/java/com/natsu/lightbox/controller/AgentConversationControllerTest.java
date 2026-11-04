package com.natsu.lightbox.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.common.PageResponse;
import com.natsu.lightbox.entity.UserEntity;
import com.natsu.lightbox.security.LoginUser;
import com.natsu.lightbox.service.agent.AgentConversationService;
import com.natsu.lightbox.vo.AgentConversationResponse;
import com.natsu.lightbox.vo.AgentMessageResponse;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class AgentConversationControllerTest {

    private AgentConversationService conversationService;
    private AgentConversationController controller;

    @BeforeEach
    void setUp() {
        conversationService = Mockito.mock(AgentConversationService.class);
        controller = new AgentConversationController(conversationService);

        UserEntity user = new UserEntity();
        user.setId(7L);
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
    void createConversationShouldUseAuthenticatedUser() {
        AgentConversationResponse expected =
                AgentConversationResponse.builder().id(10L).title("Planning").build();
        when(conversationService.createConversation(7L, "Planning")).thenReturn(expected);

        var response =
                controller.createConversation(new AgentConversationController.CreateConversationRequest("Planning"));

        assertThat(response.getData()).isSameAs(expected);
        verify(conversationService).createConversation(7L, "Planning");
    }

    @Test
    void listMessagesShouldUseAuthenticatedUser() {
        PageResponse<AgentMessageResponse> expected = PageResponse.<AgentMessageResponse>builder()
                .pageNum(1)
                .pageSize(50)
                .total(0)
                .records(List.of())
                .build();
        when(conversationService.listMessages(7L, 10L, 1, 50)).thenReturn(expected);

        var response = controller.listMessages(10L, 1, 50);

        assertThat(response.getData()).isSameAs(expected);
        verify(conversationService).listMessages(7L, 10L, 1, 50);
    }

    @Test
    void deleteConversationShouldUseAuthenticatedUser() {
        controller.deleteConversation(10L);

        verify(conversationService).deleteConversation(7L, 10L);
    }
}
