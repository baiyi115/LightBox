package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class AgentServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AiClient aiClient;
    private NoteSearchService noteSearchService;
    private NoteService noteService;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private AgentService agentService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        aiClient = mock(AiClient.class);
        noteSearchService = mock(NoteSearchService.class);
        noteService = mock(NoteService.class);
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        agentService = new AgentService(aiClient, noteSearchService, noteService, redisTemplate, objectMapper);
    }

    @Test
    void shouldScopeSessionsByUserId() {
        when(aiClient.chatWithTools(any(), any())).thenReturn("done");
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(7L, "continue", "session-1", events::add);

        verify(valueOperations).get("agent:session:7:session-1");
        verify(valueOperations).set(eq("agent:session:7:session-1"), any(String.class), any(Duration.class));
        assertThat(events).anyMatch(event -> "session_id".equals(event.type()) && "session-1".equals(event.data()));
    }

    @Test
    void getNoteContentShouldUseNoteDetailInsteadOfSearchIndex() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("get_note_content", "{\"note_id\":100}"))
            .thenReturn("done");
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Source")
            .contentMd("# Fresh content")
            .tags(List.of())
            .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "read note", null, events::add);

        assertThat(events).anyMatch(event -> "tool_result".equals(event.type())
            && event.data().contains("# Fresh content"));
        verify(noteService).getNoteDetail(100L);
        verify(noteSearchService, never()).getNoteContentById(any(), any());
    }

    @Test
    void executeShouldIncludeCurrentNoteContextForThisTurn() {
        when(aiClient.chatWithTools(any(), any())).thenReturn("done");
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Project Plan")
            .contentMd("# Roadmap\nShip agent context")
            .tags(List.of())
            .build());

        agentService.execute(1L, "summarize current page", null, 100L, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatWithTools(messagesCaptor.capture(), any());
        assertThat(messagesCaptor.getValue()).extracting(AgentMessage::getContent)
            .anyMatch(content -> content != null
                && content.contains("Current note context")
                && content.contains("Project Plan")
                && content.contains("Ship agent context"));
    }

    @Test
    void updateNoteShouldCreatePendingActionWithoutWritingNote() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("update_note", "{\"note_id\":100,\"content\":\"new body\"}"))
            .thenReturn("done");
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "update note", null, events::add);

        assertThat(events).anyMatch(event -> "action_request".equals(event.type())
            && "update_note".equals(event.name())
            && event.data().contains("new body"));
        verify(noteService, never()).updateNote(any(), any());
        verify(valueOperations).set(eq("agent:action:1:" + actionIdFrom(events)), any(String.class), any(Duration.class));
    }

    @Test
    void executeShouldEmitErrorAfterMaximumToolCallRounds() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("search_notes", "{\"query\":\"roadmap\"}"));
        when(noteSearchService.aiSemanticSearch("roadmap", 1L)).thenReturn(List.of());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "keep searching", null, events::add);

        assertThat(events).anyMatch(event -> "error".equals(event.type())
            && event.data().contains("maximum tool-call rounds"));
        verify(aiClient, org.mockito.Mockito.times(5)).chatWithTools(any(), any());
    }

    @Test
    void approveActionShouldPreserveFieldsNotProvidedByTool() throws Exception {
        String actionId = "action-1";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("update_note")
            .noteId(100L)
            .contentMd("new body")
            .build();
        when(valueOperations.get("agent:action:1:" + actionId)).thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Original title")
            .contentMd("old body")
            .folderId(2L)
            .parentId(3L)
            .sortOrder(4)
            .pinned(true)
            .tags(List.of(TagResponse.builder().id(11L).name("Java").build()))
            .build());

        AgentActionApproveResponse response = agentService.approveAction(1L, actionId);

        ArgumentCaptor<UpdateNoteRequest> requestCaptor = ArgumentCaptor.forClass(UpdateNoteRequest.class);
        verify(noteService).updateNote(eq(100L), requestCaptor.capture());
        verify(redisTemplate).delete("agent:action:1:" + actionId);
        assertThat(response.getNoteId()).isEqualTo(100L);
        UpdateNoteRequest request = requestCaptor.getValue();
        assertThat(request.getTitle()).isEqualTo("Original title");
        assertThat(request.getContentMd()).isEqualTo("new body");
        assertThat(request.getFolderId()).isEqualTo(2L);
        assertThat(request.getParentId()).isEqualTo(3L);
        assertThat(request.getSortOrder()).isEqualTo(4);
        assertThat(request.getPinned()).isTrue();
        assertThat(request.getTagIds()).containsExactly(11L);
    }

    private String toolCall(String name, String arguments) throws Exception {
        return objectMapper.writeValueAsString(java.util.Map.of(
            "tool_calls", List.of(java.util.Map.of(
                "id", "call-1",
                "function", java.util.Map.of(
                    "name", name,
                    "arguments", arguments)))));
    }

    private String actionIdFrom(List<AgentEvent> events) throws Exception {
        AgentEvent event = events.stream()
            .filter(item -> "action_request".equals(item.type()))
            .findFirst()
            .orElseThrow();
        return objectMapper.readTree(event.data()).get("actionId").asText();
    }
}
