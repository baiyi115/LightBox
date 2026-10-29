package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.natsu.lightbox.service.search.NoteSearchService;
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
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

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
    private AgentPendingActionStore pendingActionStore;
    private AgentToolExecutor toolExecutor;
    private AgentContextBudget contextBudget;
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
        pendingActionStore = new AgentPendingActionStore(redisTemplate, objectMapper, conversationService);
        contextBudget = new AgentContextBudget(aiProperties);
        toolExecutor = new AgentToolExecutor(
            noteSearchService, noteService, folderService, pendingActionStore, contextBudget, objectMapper);
        agentService = new AgentService(
            aiClient, conversationService, pendingActionStore, toolExecutor, contextBudget, objectMapper);
    }

    @Test
    void shouldPersistConversationTurnAndKeepLegacySessionCompatibility() {
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(7L, "continue", "session-1", events::add);

        verify(conversationService).resolveConversation(7L, null, "session-1", "continue");
        verify(conversationService).beginTurn(7L, 88L, "continue");
        verify(conversationService).completeAssistant(eq(102L), eq("done"), any(String.class));
        assertThat(events).anyMatch(event -> "conversation_id".equals(event.type()) && "88".equals(event.data()));
        assertThat(events).anyMatch(event -> "session_id".equals(event.type()) && "88".equals(event.data()));
    }

    @Test
    void retryShouldReplaceStoredAnswerInsteadOfAddingTurn() {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "new answer"));
        when(conversationService.beginTurn(any(), any(), any(), eq(true)))
            .thenReturn(new AgentConversationService.AgentTurn(88L, null, 103L));

        agentService.execute(1L, "repeat", 88L, null, null,
            new AgentService.RetryRequest(null), null, event -> {});

        verify(conversationService).prepareRetry(1L, 88L, null);
        verify(conversationService).beginTurn(1L, 88L, "repeat", true);
        verify(conversationService, never()).beginTurn(any(), any(), any());
        verify(conversationService).completeAssistant(eq(103L), eq("new answer"), any(String.class));
    }

    @Test
    void getNoteContentShouldUseNoteDetailInsteadOfSearchIndex() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Source")
            .contentMd("# Fresh content")
            .tags(List.of())
            .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "read note", null, events::add);

        assertThat(events).anyMatch(event -> "tool_result".equals(event.type())
            && event.data().contains("# Fresh content"));
        verify(noteService).getFreshNoteDetail(100L);
        verify(noteSearchService, never()).search(any(com.natsu.lightbox.dto.NoteSearchRequest.class));
    }

    @Test
    void executeShouldRejectConcurrentRunsForSameConversation() throws Exception {
        CountDownLatch enteredModel = new CountDownLatch(1);
        CountDownLatch releaseModel = new CountDownLatch(1);
        AtomicReference<Throwable> backgroundFailure = new AtomicReference<>();
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> {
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
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Source")
            .contentMd("# Fresh content")
            .tags(List.of())
            .build());

        agentService.execute(1L, "read note", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, org.mockito.Mockito.times(2)).chatStream(messagesCaptor.capture(), any(), any());
        List<AgentMessage> secondRoundMessages = messagesCaptor.getAllValues().get(1);
        AgentMessage toolMessage = secondRoundMessages.stream()
            .filter(message -> "tool".equals(message.getRole()))
            .findFirst()
            .orElseThrow();
        assertThat(toolMessage.getToolCallId()).isEqualTo("call-1");
        assertThat(toolMessage.getContent()).endsWith("Note content: # Fresh content");
    }

    @Test
    void executeShouldLimitToolResultBeforeNextChatRound() throws Exception {
        aiProperties.getContext().setMaxToolResultTokens(128);
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Large note")
            .contentMd("内容".repeat(2000))
            .tags(List.of())
            .build());

        agentService.execute(1L, "read note", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, times(2)).chatStream(messagesCaptor.capture(), any(), any());
        AgentMessage toolMessage = messagesCaptor.getAllValues().get(1).stream()
            .filter(message -> "tool".equals(message.getRole()))
            .findFirst()
            .orElseThrow();
        assertThat(toolMessage.getContent()).endsWith("...[truncated]");
        assertThat(toolMessage.getContent().length()).isLessThan(300);
    }

    @Test
    void listFoldersShouldReturnUserFolderIdsAndPaths() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("list_folders", "{}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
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
        verify(aiClient, org.mockito.Mockito.times(2)).chatStream(any(),
            org.mockito.ArgumentMatchers.argThat(tools -> tools != null && tools.toString().contains("list_folders")),
            any());
    }

    @Test
    void searchNotesShouldExposeReferencesAndTopNoteContent() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("search_notes", "{\"query\":\"roadmap\"}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "The deployment plan is documented in [100]."));
        when(noteSearchService.searchNotes("roadmap", 1L)).thenReturn(List.of(
            new AiSearchReference(100L, "Roadmap", "Deployment excerpt")));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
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
        verify(aiClient, org.mockito.Mockito.times(2)).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getRole()).isEqualTo("system");
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getContent()).contains("exact ID");
    }

    @Test
    void executeShouldIncludeCurrentNoteContextForThisTurn() {
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Project Plan")
            .contentMd("# Roadmap\nShip agent context")
            .tags(List.of())
            .build());

        agentService.execute(1L, "summarize current page", null, 100L, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getValue()).extracting(AgentMessage::getContent)
            .anyMatch(content -> content != null
                && content.contains("Current note context")
                && content.contains("Project Plan")
                && content.contains("Ship agent context"));
    }

    @Test
    void updateNoteShouldCreatePendingActionWithoutWritingNote() throws Exception {
        long startedAt = System.currentTimeMillis();
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("update_note", "{\"note_id\":100,\"content\":\"new body\"}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder().id(100L).version(7L).contentMd("old body").title("Title").tags(List.of()).build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "update note", null, events::add);

        assertThat(events).anyMatch(event -> "action_request".equals(event.type())
            && "update_note".equals(event.name())
            && event.data().contains("new body"));
        assertThat(events).anyMatch(event -> "tool_call".equals(event.type())
            && "call-1".equals(event.id()));
        assertThat(events).anyMatch(event -> "tool_result".equals(event.type())
            && "call-1".equals(event.id()));
        AgentEvent actionEvent = events.stream()
            .filter(event -> "action_request".equals(event.type()))
            .findFirst()
            .orElseThrow();
        var actionJson = objectMapper.readTree(actionEvent.data());
        assertThat(actionJson.path("toolCallId").asText()).isEqualTo("call-1");
        assertThat(actionJson.path("expiresAt").asLong()).isGreaterThan(startedAt);
        verify(noteService, never()).updateNote(any(), any());
        verify(valueOperations).set(eq("agent:action:1:" + actionIdFrom(events)), any(String.class), any(Duration.class));
    }

    @Test
    void writeToolsShouldRequireAConfirmationCardInsteadOfProseConfirmation() {
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));

        agentService.execute(1L, "update my note", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Map<String, Object>>> toolsCaptor = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), toolsCaptor.capture(), any());
        String systemPrompt = messagesCaptor.getValue().get(0).getContent();
        assertThat(systemPrompt)
            .contains("MUST call create_note or update_note")
            .contains("Do not ask for confirmation only in prose");

        Map<String, Object> updateTool = toolsCaptor.getValue().stream()
            .map(tool -> (Map<String, Object>) tool.get("function"))
            .filter(function -> "update_note".equals(function.get("name")))
            .findFirst()
            .orElseThrow();
        assertThat(updateTool.get("description").toString())
            .contains("does not modify")
            .contains("confirmation card");
    }

    @Test
    void executeShouldDropOldHistoryWhenFullRequestBudgetIsExceeded() {
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(conversationService.loadModelContext(any(), any())).thenReturn(List.of(
            AgentMessage.user("oldest-" + "旧".repeat(5000)),
            AgentMessage.assistant("recent-" + "新".repeat(5000)),
            AgentMessage.user("latest-" + "近".repeat(5000))));

        agentService.execute(1L, "current question", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getValue()).extracting(AgentMessage::getContent)
            .noneMatch(content -> content != null && content.startsWith("oldest-"))
            .anyMatch(content -> "current question".equals(content));
    }

    @Test
    void executeShouldCompactOversizedCurrentQuestionBeforeCallingModel() {
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        String oversizedQuery = "问题".repeat(6000);

        agentService.execute(1L, oversizedQuery, null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), any(), any());
        AgentMessage sentQuestion = messagesCaptor.getValue().stream()
            .filter(message -> "user".equals(message.getRole()))
            .reduce((first, second) -> second)
            .orElseThrow();
        assertThat(sentQuestion.getContent()).endsWith("...[truncated]");
        assertThat(sentQuestion.getContent().length()).isLessThan(oversizedQuery.length());
    }

    @Test
    void executeShouldEmitErrorAfterMaximumToolCallRounds() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), toolCall("search_notes", "{\"query\":\"roadmap\"}")));
        when(noteSearchService.searchNotes("roadmap", 1L)).thenReturn(List.of());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "keep searching", null, events::add);

        assertThat(events).anyMatch(event -> "error".equals(event.type())
            && event.data().contains("最大工具调用轮数"));
        verify(conversationService).failAssistant(eq(102L),
            org.mockito.ArgumentMatchers.contains("最大工具调用轮数"), any(String.class));
        verify(aiClient, org.mockito.Mockito.times(5)).chatStream(any(), any(), any());
    }

    @Test
    void approveActionShouldPreserveFieldsNotProvidedByTool() throws Exception {
        String actionId = "action-1";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("update_note")
            .noteId(100L)
            .expectedVersion(7L)
            .contentMd("new body")
            .build();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:" + actionId))))
            .thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L)
            .title("Original title")
            .contentMd("old body")
            .folderId(2L)
            .parentId(3L)
            .sortOrder(4)
            .pinned(true)
            .version(7L)
            .tags(List.of(TagResponse.builder().id(11L).name("Java").build()))
            .build());

        AgentActionApproveResponse response = agentService.approveAction(1L, actionId);

        ArgumentCaptor<UpdateNoteRequest> requestCaptor = ArgumentCaptor.forClass(UpdateNoteRequest.class);
        verify(noteService).updateNote(eq(100L), requestCaptor.capture());
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of("agent:action:1:" + actionId)));
        assertThat(response.getNoteId()).isEqualTo(100L);
        UpdateNoteRequest request = requestCaptor.getValue();
        assertThat(request.getTitle()).isEqualTo("Original title");
        assertThat(request.getContentMd()).isEqualTo("new body");
        assertThat(request.getFolderId()).isEqualTo(2L);
        assertThat(request.getParentId()).isEqualTo(3L);
        assertThat(request.getSortOrder()).isEqualTo(4);
        assertThat(request.getPinned()).isTrue();
        assertThat(request.getTagIds()).containsExactly(11L);
        assertThat(request.getExpectedVersion()).isEqualTo(7L);
    }

    @Test
    void approveActionShouldAllowExplicitlyClearingNoteContent() throws Exception {
        String actionId = "action-clear";
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("update_note")
            .noteId(100L)
            .expectedVersion(7L)
            .contentMd("")
            .build();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:" + actionId))))
            .thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder()
            .id(100L).version(7L)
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
        String actionKey = "agent:action:1:" + actionId;
        AgentPendingAction action = AgentPendingAction.builder()
            .actionId(actionId)
            .userId(1L)
            .type("create_note")
            .title("Created once")
            .contentMd("body")
            .build();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of(actionKey))))
            .thenReturn(objectMapper.writeValueAsString(action))
            .thenReturn(null);
        when(noteService.createNote(any())).thenReturn(200L);

        agentService.approveAction(1L, actionId);

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("expired or not found");
        verify(noteService, times(1)).createNote(any());
        ArgumentCaptor<RedisScript<String>> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        verify(redisTemplate, times(2)).execute(scriptCaptor.capture(), eq(List.of(actionKey)));
        assertThat(scriptCaptor.getValue().getScriptAsString())
            .contains("redis.call('GET'")
            .contains("redis.call('DEL'");
        verify(valueOperations, never()).getAndDelete(any());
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
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:" + actionId))))
            .thenReturn(objectMapper.writeValueAsString(action));
        when(noteService.createNote(any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId))
            .isInstanceOf(IllegalStateException.class);

        verify(valueOperations).set(
            eq("agent:action:1:" + actionId),
            eq(objectMapper.writeValueAsString(action)),
            eq(Duration.ofMinutes(10)));
    }

    @Test
    void oldProposalMustNotOverwriteNoteEditedAfterToolRead() throws Exception {
        var proposal = AgentPendingAction.builder().actionId("stale").userId(1L).type("update_note")
            .noteId(100L).expectedVersion(7L).contentMd("AI content").build();
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("agent:action:1:stale"))))
            .thenReturn(objectMapper.writeValueAsString(proposal));
        when(noteService.getFreshNoteDetail(100L)).thenReturn(NoteDetailResponse.builder().id(100L).version(8L).contentMd("User edit").build());
        assertThatThrownBy(() -> agentService.approveAction(1L,"stale")).isInstanceOf(BusinessException.class);
        verify(noteService,never()).updateNote(any(),any());
    }

    @Test
    void updateWithoutPriorReadMustNotCreateProposal() {
        when(aiClient.chatStream(any(),any(),any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2),toolCall("update_note","{\"note_id\":100,\"content\":\"new\"}")))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2),"done"));
        List<AgentEvent> events=new ArrayList<>(); agentService.execute(1L,"edit",null,events::add);
        assertThat(events).noneMatch(event -> "action_request".equals(event.type()));
        verify(valueOperations,never()).set(anyString(),anyString(),any(Duration.class));
    }

    private String toolCall(String name, String arguments) {
        try {
            return objectMapper.writeValueAsString(java.util.Map.of(
                "tool_calls", List.of(java.util.Map.of(
                    "id", "call-1",
                    "function", java.util.Map.of(
                        "name", name,
                        "arguments", arguments)))));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private String actionIdFrom(List<AgentEvent> events) throws Exception {
        AgentEvent event = events.stream()
            .filter(item -> "action_request".equals(item.type()))
            .findFirst()
            .orElseThrow();
        return objectMapper.readTree(event.data()).get("actionId").asText();
    }

    @Test
    void finalAnswerShouldStreamAsAnswerDeltas() {
        when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "ABCDEFGHI"));
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "hello", null, events::add);

        List<String> deltas = events.stream()
            .filter(event -> "answer_delta".equals(event.type()))
            .map(AgentEvent::data)
            .toList();
        assertThat(deltas).isNotEmpty();
        assertThat(String.join("", deltas)).isEqualTo("ABCDEFGHI");
        assertThat(events).anyMatch(event -> "answer".equals(event.type()) && "ABCDEFGHI".equals(event.data()));
        verify(conversationService).completeAssistant(eq(102L), eq("ABCDEFGHI"), any(String.class));
    }

    private void stubChatStream(String first, String... rest) {
        org.mockito.stubbing.OngoingStubbing<String> stubbing = when(aiClient.chatStream(any(), any(), any()))
            .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), first));
        for (String value : rest) {
            stubbing = stubbing.thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), value));
        }
    }

    private String emitStreamAnswer(java.util.function.Consumer<String> onChunk, String answer) {
        if (answer != null && !answer.isBlank() && !answer.trim().startsWith("{") && onChunk != null) {
            // Stream final answers in small chunks so answer_delta is exercised.
            int size = Math.max(1, answer.length() / 3);
            for (int i = 0; i < answer.length(); i += size) {
                onChunk.accept(answer.substring(i, Math.min(answer.length(), i + size)));
            }
        }
        return answer;
    }
}
