package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.common.exception.BusinessException;
import com.natsu.lightbox.dto.UpdateNoteRequest;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.service.FolderService;
import com.natsu.lightbox.service.NoteSearchService;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.FolderTreeNodeResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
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
    private FolderService folderService;
    private AgentConversationService conversationService;
    private AiProperties aiProperties;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOperations;
    private AgentService agentService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        aiClient = mock(AiClient.class);
        noteSearchService = mock(NoteSearchService.class);
        noteService = mock(NoteService.class);
        folderService = mock(FolderService.class);
        conversationService = mock(AgentConversationService.class);
        aiProperties = new AiProperties();
        redisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        AgentConversationEntity conversation = new AgentConversationEntity();
        conversation.setId(88L);
        conversation.setUserId(1L);
        when(conversationService.resolveConversation(any(), any(), any(), any())).thenReturn(conversation);
        when(conversationService.loadModelContext(any(), any())).thenReturn(List.of());
        when(conversationService.beginTurn(any(), any(), any()))
            .thenReturn(new AgentConversationService.AgentTurn(88L, 101L, 102L));
        agentService = new AgentService(
            aiClient, noteSearchService, noteService, folderService, conversationService,
            aiProperties, redisTemplate, objectMapper);
    }

    @Test
    void shouldPersistConversationTurnAndKeepLegacySessionCompatibility() {
        when(aiClient.chatWithTools(any(), any())).thenReturn("done");
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(7L, "continue", "session-1", events::add);

        verify(conversationService).resolveConversation(7L, null, "session-1", "continue");
        verify(conversationService).beginTurn(7L, 88L, "continue");
        verify(conversationService).completeAssistant(eq(102L), eq("done"), any(String.class));
        assertThat(events).anyMatch(event -> "conversation_id".equals(event.type()) && "88".equals(event.data()));
        assertThat(events).anyMatch(event -> "session_id".equals(event.type()) && "88".equals(event.data()));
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
    void executeShouldRejectConcurrentRunsForSameConversation() throws Exception {
        CountDownLatch enteredModel = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        AtomicReference<Throwable> backgroundFailure = new AtomicReference<>();
        when(aiClient.chatWithTools(any(), any())).thenAnswer(invocation -> {
            enteredModel.countDown();
            if (!releaseModel.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("test timed out");
            }
            return "done";
        });
        Thread firstRun = new Thread(() -> {
            try {
                agentService.execute(1L, "first", 88L, null, null, event -> {});
            } catch (Throwable error) {
                backgroundFailure.set(error);
            }
        });
        firstRun.start();
        assertThat(enteredModel.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> agentService.execute(1L, "second", 88L, null, null, event -> {}))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("already generating");

        releaseModel.countDown();
        firstRun.join(5000);
        assertThat(backgroundFailure.get()).isNull();
        verify(conversationService, times(1)).beginTurn(any(), any(), any());
    }

    @Test
    void executeShouldSendCompletedToolResultToNextChatRound() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("get_note_content", "{\"note_id\":100}"))
            .thenReturn("done");
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Source")
            .contentMd("# Fresh content")
            .tags(List.of())
            .build());

        agentService.execute(1L, "read note", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, org.mockito.Mockito.times(2)).chatWithTools(messagesCaptor.capture(), any());
        List<AgentMessage> secondRoundMessages = messagesCaptor.getAllValues().get(1);
        AgentMessage toolMessage = secondRoundMessages.stream()
            .filter(message -> "tool".equals(message.getRole()))
            .findFirst()
            .orElseThrow();
        assertThat(toolMessage.getToolCallId()).isEqualTo("call-1");
        assertThat(toolMessage.getContent()).isEqualTo("Note content: # Fresh content");
    }

    @Test
    void executeShouldLimitToolResultBeforeNextChatRound() throws Exception {
        aiProperties.getContext().setMaxToolResultTokens(128);
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("get_note_content", "{\"note_id\":100}"))
            .thenReturn("done");
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Large note")
            .contentMd("内容".repeat(2000))
            .tags(List.of())
            .build());

        agentService.execute(1L, "read note", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, times(2)).chatWithTools(messagesCaptor.capture(), any());
        AgentMessage toolMessage = messagesCaptor.getAllValues().get(1).stream()
            .filter(message -> "tool".equals(message.getRole()))
            .findFirst()
            .orElseThrow();
        assertThat(toolMessage.getContent()).endsWith("...[truncated]");
        assertThat(toolMessage.getContent().length()).isLessThan(300);
    }

    @Test
    void listFoldersShouldReturnUserFolderIdsAndPaths() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("list_folders", "{}"))
            .thenReturn("done");
        FolderTreeNodeResponse child = FolderTreeNodeResponse.builder()
            .id(11L)
            .name("Spring")
            .parentId(10L)
            .build();
        FolderTreeNodeResponse root = FolderTreeNodeResponse.builder()
            .id(10L)
            .name("Java 学习")
            .children(List.of(child))
            .build();
        when(folderService.getFolderTree()).thenReturn(List.of(root));
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "保存到 Spring 文件夹", null, events::add);

        assertThat(events).anyMatch(event -> "tool_result".equals(event.type())
            && event.data().contains("[10] Java 学习")
            && event.data().contains("[11] Java 学习 / Spring"));
        verify(folderService).getFolderTree();
        verify(aiClient, org.mockito.Mockito.times(2)).chatWithTools(any(),
            org.mockito.ArgumentMatchers.argThat(tools -> tools.toString().contains("list_folders")));
    }

    @Test
    void searchNotesShouldExposeReferencesAndTopNoteContent() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("search_notes", "{\"query\":\"roadmap\"}"))
            .thenReturn("The deployment plan is documented in [100].");
        when(noteSearchService.searchNotes("roadmap", 1L)).thenReturn(List.of(
            new AiSearchReference(100L, "Roadmap", "Deployment excerpt")));
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Roadmap")
            .contentMd("# Deployment\nShip on Friday")
            .tags(List.of())
            .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "When do we deploy?", null, events::add);

        assertThat(events).anyMatch(event -> "references".equals(event.type())
            && event.data().contains("\"noteId\":100")
            && event.data().contains("Deployment excerpt"));
        assertThat(events).anyMatch(event -> "tool_result".equals(event.type())
            && event.data().contains("[100] Roadmap")
            && event.data().contains("Excerpt: Deployment excerpt")
            && event.data().contains("Ship on Friday"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, org.mockito.Mockito.times(2)).chatWithTools(messagesCaptor.capture(), any());
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getRole()).isEqualTo("system");
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getContent()).contains("exact ID");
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
    void executeShouldDropOldHistoryWhenFullRequestBudgetIsExceeded() {
        when(aiClient.chatWithTools(any(), any())).thenReturn("done");
        when(conversationService.loadModelContext(any(), any())).thenReturn(List.of(
            AgentMessage.user("oldest-" + "旧".repeat(5000)),
            AgentMessage.assistant("recent-" + "新".repeat(5000)),
            AgentMessage.user("latest-" + "近".repeat(5000))));

        agentService.execute(1L, "current question", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatWithTools(messagesCaptor.capture(), any());
        assertThat(messagesCaptor.getValue()).extracting(AgentMessage::getContent)
            .noneMatch(content -> content != null && content.startsWith("oldest-"))
            .anyMatch(content -> "current question".equals(content));
    }

    @Test
    void executeShouldCompactOversizedCurrentQuestionBeforeCallingModel() {
        when(aiClient.chatWithTools(any(), any())).thenReturn("done");
        String oversizedQuery = "问题".repeat(6000);

        agentService.execute(1L, oversizedQuery, null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatWithTools(messagesCaptor.capture(), any());
        AgentMessage sentQuestion = messagesCaptor.getValue().stream()
            .filter(message -> "user".equals(message.getRole()))
            .reduce((first, second) -> second)
            .orElseThrow();
        assertThat(sentQuestion.getContent()).endsWith("...[truncated]");
        assertThat(sentQuestion.getContent().length()).isLessThan(oversizedQuery.length());
    }

    @Test
    void executeShouldEmitErrorAfterMaximumToolCallRounds() throws Exception {
        when(aiClient.chatWithTools(any(), any()))
            .thenReturn(toolCall("search_notes", "{\"query\":\"roadmap\"}"));
        when(noteSearchService.searchNotes("roadmap", 1L)).thenReturn(List.of());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "keep searching", null, events::add);

        assertThat(events).anyMatch(event -> "error".equals(event.type())
            && event.data().contains("maximum tool-call rounds"));
        verify(conversationService).failAssistant(eq(102L),
            org.mockito.ArgumentMatchers.contains("maximum tool-call rounds"), any(String.class));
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
        when(valueOperations.getAndDelete("agent:action:1:" + actionId))
            .thenReturn(objectMapper.writeValueAsString(action));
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
        verify(valueOperations).getAndDelete("agent:action:1:" + actionId);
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

    @Test
    void approveActionShouldAllowExplicitlyClearingNoteContent() throws Exception {
        String actionId = "action-clear";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("update_note")
            .noteId(100L)
            .contentMd("")
            .build();
        when(valueOperations.getAndDelete("agent:action:1:" + actionId))
            .thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.getNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Original title")
            .contentMd("old body")
            .tags(List.of())
            .build());

        agentService.approveAction(1L, actionId);

        ArgumentCaptor<UpdateNoteRequest> requestCaptor = ArgumentCaptor.forClass(UpdateNoteRequest.class);
        verify(noteService).updateNote(eq(100L), requestCaptor.capture());
        assertThat(requestCaptor.getValue().getContentMd()).isEmpty();
    }

    @Test
    void approveActionShouldAtomicallyClaimPendingAction() throws Exception {
        String actionId = "action-once";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("create_note")
            .title("Created once")
            .contentMd("body")
            .build();
        when(valueOperations.getAndDelete("agent:action:1:" + actionId))
            .thenReturn(objectMapper.writeValueAsString(action))
            .thenReturn(null);
        when(noteService.createNote(any())).thenReturn(200L);

        agentService.approveAction(1L, actionId);

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("expired or not found");
        verify(noteService, times(1)).createNote(any());
    }

    @Test
    void approveActionShouldRestoreClaimWhenWriteFails() throws Exception {
        String actionId = "action-retry";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("create_note")
            .title("Retry later")
            .contentMd("body")
            .build();
        when(valueOperations.getAndDelete("agent:action:1:" + actionId))
            .thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.createNote(any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId))
            .isInstanceOf(IllegalStateException.class);

        verify(valueOperations).set(
            eq("agent:action:1:" + actionId),
            eq(objectMapper.writeValueAsString(action)),
            eq(Duration.ofMinutes(10)));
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
