package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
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
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.AgentActionApproveResponse;
import com.natsu.lightbox.vo.NoteDetailResponse;
import com.natsu.lightbox.vo.TagResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AgentServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AiClient aiClient;
    private NoteSearchService noteSearchService;
    private NoteService noteService;
    private AgentConversationService conversationService;
    private AiProperties aiProperties;
    private AgentPendingActionService pendingActions;
    private AgentToolExecutor toolExecutor;
    private AgentContextBudget contextBudget;
    private AgentRunService agentRunService;
    private AgentService agentService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        aiClient = mock(AiClient.class);
        noteSearchService = mock(NoteSearchService.class);
        noteService = mock(NoteService.class);
        conversationService = mock(AgentConversationService.class);
        aiProperties = new AiProperties();
        pendingActions = mock(AgentPendingActionService.class);
        AgentConversationEntity conversation = new AgentConversationEntity();
        conversation.setId(88L);
        conversation.setUserId(1L);
        when(conversationService.resolveConversation(any(), any(), any(), any()))
                .thenReturn(conversation);
        when(conversationService.loadModelContext(any(), any())).thenReturn(List.of());
        when(conversationService.beginTurn(any(), any(), any()))
                .thenReturn(new AgentConversationService.AgentTurn(88L, 101L, 102L));
        contextBudget = new AgentContextBudget(aiProperties);
        toolExecutor = new AgentToolExecutor(
                noteSearchService,
                noteService,
                pendingActions,
                contextBudget,
                objectMapper,
                mock(AgentNoteBrowser.class));
        agentRunService = mock(AgentRunService.class);
        AgentRunEntity run = new AgentRunEntity();
        run.setId(500L);
        when(agentRunService.createAndAcquireRun(any(), any(), any(), any(), any()))
                .thenReturn(run);
        org.mockito.Mockito.doAnswer(invocation -> {
                    java.util.function.Consumer<AgentEvent> publisher = invocation.getArgument(2);
                    publisher.accept(invocation.getArgument(1));
                    return null;
                })
                .when(agentRunService)
                .publishEvent(any(), any(), any());
        agentService = new AgentService(
                aiClient,
                conversationService,
                pendingActions,
                toolExecutor,
                contextBudget,
                objectMapper,
                agentRunService);
    }

    @Test
    void initializationFailureSettlesRunAndAssistantWithoutCallingModel() {
        org.mockito.Mockito.doThrow(new IllegalStateException("link failed"))
                .when(agentRunService)
                .linkAssistant(500L, 102L);
        assertThatThrownBy(() -> agentService.execute(1L, "hello", "88", event -> {}))
                .isInstanceOf(IllegalStateException.class);
        verify(conversationService).failAssistant(eq(102L), any(String.class), eq(null));
        verify(agentRunService).transitionStatus(eq(500L), eq(AgentRunService.STATUS_FAILED), any(String.class));
        verify(agentRunService).releaseRunLock(88L, 500L);
        org.mockito.Mockito.verifyNoInteractions(aiClient);
    }

    @Test
    void shouldPersistConversationTurnAndKeepLegacySessionCompatibility() {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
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

        agentService.execute(1L, "repeat", 88L, null, null, new AgentService.RetryRequest(null), null, event -> {});

        verify(conversationService).prepareRetry(1L, 88L, null);
        verify(conversationService).beginTurn(1L, 88L, "repeat", true);
        verify(conversationService, never()).beginTurn(any(), any(), any());
        verify(conversationService).completeAssistant(eq(103L), eq("new answer"), any(String.class));
    }

    @Test
    void batchEvidenceShouldReachNextModelRequestAndPersistCoverageWithoutNewSideEffects() throws Exception {
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .version(2L)
                        .title("First")
                        .contentMd("first full evidence")
                        .build());
        when(noteService.getFreshNoteDetail(200L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(200L)
                        .version(5L)
                        .title("Second")
                        .contentMd("second full evidence")
                        .build());
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2),
                        toolCall("read_notes_batch", "{\"notes\":[{\"note_id\":100},{\"note_id\":200}]}")))
                .thenAnswer(invocation -> {
                    List<AgentMessage> messages = invocation.getArgument(0);
                    AgentMessage result = messages.stream()
                            .filter(m -> "tool".equals(m.getRole()))
                            .findFirst()
                            .orElseThrow();
                    var rows = objectMapper.readTree(result.getContent()).path("notes");
                    assertThat(rows.get(0).path("content").asText()).isEqualTo("first full evidence");
                    assertThat(rows.get(1).path("content").asText()).isEqualTo("second full evidence");
                    assertThat(messages.get(messages.size() - 1).getContent())
                            .contains("fully read=2", "evidence_steps=[1]");
                    return emitStreamAnswer(invocation.getArgument(2), "comparison [E500_1] [E500_2]");
                });
        agentService.execute(1L, "compare sources 100 and 200", null, event -> {});
        ArgumentCaptor<String> saved = ArgumentCaptor.forClass(String.class);
        verify(conversationService).completeAssistant(eq(102L), eq("comparison [E500_1] [E500_2]"), saved.capture());
        var coverage = objectMapper.readTree(saved.getValue()).path("read_coverage");
        assertThat(coverage.size()).isEqualTo(2);
        assertThat(coverage.get(0).path("complete").asBoolean()).isTrue();
        assertThat(coverage.get(1).path("version").asLong()).isEqualTo(5);
        verify(aiClient, times(2)).chatStream(any(), any(), any());
        verify(noteService, never()).updateNote(any(), any());
        verify(pendingActions, never()).save(any());
    }

    @Test
    void getNoteContentShouldUseNoteDetailInsteadOfSearchIndex() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation ->
                        emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .title("Source")
                        .contentMd("# Fresh content")
                        .tags(List.of())
                        .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "read note", null, events::add);

        assertThat(events)
                .anyMatch(event ->
                        "tool_result".equals(event.type()) && event.data().contains("# Fresh content"));
        verify(noteService).getFreshNoteDetail(100L);
        verify(noteSearchService, never()).search(any(com.natsu.lightbox.dto.NoteSearchRequest.class));
    }

    @Test
    void executeShouldNotStartATurnWhenTheConversationRunLockIsHeld() {
        when(agentRunService.createAndAcquireRun(any(), any(), any(), any(), any()))
                .thenThrow(new BusinessException(
                        com.natsu.lightbox.common.ResultCode.BAD_REQUEST,
                        "This conversation is already generating a response"));

        assertThatThrownBy(() -> agentService.execute(1L, "second", 88L, null, null, event -> {}))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("already generating");
        verify(conversationService, never()).beginTurn(any(), any(), any());
        verify(aiClient, never()).chatStream(any(), any(), any());
    }

    @Test
    void executeShouldSendCompletedToolResultToNextChatRound() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation ->
                        emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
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
    void readOnlyBatchShouldKeepRequestOrder() throws Exception {
        stubChatStream(
                toolCalls(List.of(
                        List.of("call-a", "get_note_content", "{\"note_id\":100}"),
                        List.of("call-b", "get_note_content", "{\"note_id\":101}"))),
                "done");
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .title("A")
                        .contentMd("alpha")
                        .tags(List.of())
                        .build());
        when(noteService.getFreshNoteDetail(101L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(101L)
                        .title("B")
                        .contentMd("beta")
                        .tags(List.of())
                        .build());

        agentService.execute(1L, "read both", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, times(2)).chatStream(messagesCaptor.capture(), any(), any());
        List<AgentMessage> toolMessages = messagesCaptor.getAllValues().get(1).stream()
                .filter(message -> "tool".equals(message.getRole()))
                .toList();
        // Both reads ran, and the ledger keeps the order the model asked for even
        // though a pool decided which finished first.
        assertThat(toolMessages).hasSize(2);
        assertThat(toolMessages.get(0).getToolCallId()).isEqualTo("call-a");
        assertThat(toolMessages.get(0).getContent()).contains("alpha");
        assertThat(toolMessages.get(1).getToolCallId()).isEqualTo("call-b");
        assertThat(toolMessages.get(1).getContent()).contains("beta");
    }

    @Test
    void executeShouldLimitToolResultBeforeNextChatRound() throws Exception {
        aiProperties.getContext().setMaxToolResultTokens(128);
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation ->
                        emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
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
        assertThat(toolMessage.getContent()).contains("next_offset=", "has_more=true");
        assertThat(contextBudget.estimateTokens(toolMessage.getContent())).isLessThanOrEqualTo(128);
    }

    @Test
    void createNoteShouldKeepParentPageOnThePendingAction() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2),
                        toolCall("create_note", "{\"title\":\"Spring\",\"content\":\"body\",\"parent_note_id\":42}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "在 Java 学习下新建页面", null, events::add);

        ArgumentCaptor<AgentPendingAction> actionCaptor = ArgumentCaptor.forClass(AgentPendingAction.class);
        verify(pendingActions).save(actionCaptor.capture());
        assertThat(actionCaptor.getValue().getParentId()).isEqualTo(42L);
        assertThat(events)
                .anyMatch(event ->
                        "action_request".equals(event.type()) && event.data().contains("\"parentId\":42"));
    }

    @Test
    void searchNotesShouldExposeReferencesAndTopNoteContent() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2), toolCall("search_notes", "{\"query\":\"roadmap\"}")))
                .thenAnswer(invocation ->
                        emitStreamAnswer(invocation.getArgument(2), "The deployment plan is documented in [100]."));
        when(noteSearchService.searchReferences(eq("roadmap"), eq(1L), anyInt()))
                .thenReturn(List.of(new AiSearchReference(100L, "Roadmap", "Deployment excerpt")));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .title("Roadmap")
                        .contentMd("# Deployment\nShip on Friday")
                        .tags(List.of())
                        .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "When do we deploy?", null, events::add);

        assertThat(events)
                .anyMatch(event -> "references".equals(event.type())
                        && event.data().contains("\"noteId\":100")
                        && event.data().contains("Deployment excerpt"));
        assertThat(events)
                .anyMatch(event -> "tool_result".equals(event.type())
                        && event.data().contains("[100] Roadmap")
                        && event.data().contains("Deployment excerpt")
                        && event.data().contains("Ship on Friday"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient, org.mockito.Mockito.times(2)).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getRole()).isEqualTo("system");
        assertThat(messagesCaptor.getAllValues().get(0).get(0).getContent()).contains("exact ID");
    }

    /**
     * A summary question asks for many hits at once. Every title has to survive into the
     * tool result: when the old renderer's output was truncated mid-list the model could
     * not see how many notes it had and kept searching with reworded keywords.
     */
    @Test
    void searchNotesWithLargeLimitShouldKeepEveryTitleInsideTheBudget() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2), toolCall("search_notes", "{\"query\":\"roadmap\",\"limit\":20}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "Summarized [101]."));
        List<AiSearchReference> references = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            references.add(new AiSearchReference(100L + i, "Roadmap " + i, "Excerpt " + i));
        }
        when(noteSearchService.searchReferences(eq("roadmap"), eq(1L), eq(20))).thenReturn(references);
        when(noteService.getFreshNoteDetail(any()))
                .thenReturn(NoteDetailResponse.builder()
                        .id(101L)
                        .title("Roadmap 1")
                        .contentMd("会议讨论了文档抽取、权限校验和下周交付计划。".repeat(100))
                        .tags(List.of())
                        .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "summarize the roadmap notes", null, events::add);

        String toolResult = events.stream()
                .filter(event -> "tool_result".equals(event.type()))
                .findFirst()
                .orElseThrow()
                .data();
        assertThat(toolResult).contains("Found 20 notes");
        for (int i = 1; i <= 20; i++) {
            assertThat(toolResult).contains("[" + (100 + i) + "] Roadmap " + i);
        }
        assertThat(contextBudget.estimateTokens(toolResult)).isLessThanOrEqualTo(contextBudget.maxToolResultTokens());
    }

    @Test
    void searchRendererShouldRespectBudgetBeforeCallerTruncation() {
        List<AiSearchReference> references = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            references.add(new AiSearchReference(100L + i, "会议纪要 " + i, "文档编号、日期与负责人。".repeat(12)));
        }
        when(noteSearchService.searchReferences("meetings", 1L, 20)).thenReturn(references);
        when(noteService.getFreshNoteDetail(any()))
                .thenReturn(NoteDetailResponse.builder()
                        .contentMd("会议讨论了文档抽取、权限校验和下周交付计划。".repeat(100))
                        .build());

        for (int budget : List.of(128, 1500, 4000)) {
            aiProperties.getContext().setMaxToolResultTokens(budget);
            String result = toolExecutor.executeTool(
                    AgentToolCall.request("search-1", "search_notes", "{\"query\":\"meetings\",\"limit\":20}"),
                    1L,
                    event -> {},
                    new AgentRunMetadata(),
                    null);

            assertThat(result).contains("Found 20 notes");
            assertThat(contextBudget.estimateTokens(result)).isLessThanOrEqualTo(budget);
        }
    }

    @Test
    void executeShouldIncludeCurrentNoteContextForThisTurn() {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .title("Project Plan")
                        .contentMd("# Roadmap\nShip agent context")
                        .tags(List.of())
                        .build());

        agentService.execute(1L, "summarize current page", null, 100L, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getValue())
                .extracting(AgentMessage::getContent)
                .anyMatch(content -> content != null
                        && content.contains("Current note context")
                        && content.contains("Project Plan")
                        && content.contains("Ship agent context"));
    }

    @Test
    void updateNoteShouldCreatePendingActionWithoutWritingNote() throws Exception {
        long startedAt = System.currentTimeMillis();
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation ->
                        emitStreamAnswer(invocation.getArgument(2), toolCall("get_note_content", "{\"note_id\":100}")))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2),
                        toolCall("update_note", "{\"note_id\":100,\"content\":\"new body\"}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .version(7L)
                        .contentMd("old body")
                        .title("Title")
                        .tags(List.of())
                        .build());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "update note", null, events::add);

        assertThat(events)
                .anyMatch(event -> "action_request".equals(event.type())
                        && "update_note".equals(event.name())
                        && event.data().contains("new body"));
        assertThat(events).anyMatch(event -> "tool_call".equals(event.type()) && "call-1".equals(event.id()));
        assertThat(events).anyMatch(event -> "tool_result".equals(event.type()) && "call-1".equals(event.id()));
        AgentEvent actionEvent = events.stream()
                .filter(event -> "action_request".equals(event.type()))
                .findFirst()
                .orElseThrow();
        var actionJson = objectMapper.readTree(actionEvent.data());
        assertThat(actionJson.path("toolCallId").asText()).isEqualTo("call-1");
        assertThat(actionJson.path("expiresAt").asLong()).isGreaterThan(startedAt);
        verify(noteService, never()).updateNote(any(), any());
        String actionId = actionIdFrom(events);
        verify(pendingActions).save(argThat(saved -> actionId.equals(saved.getActionId())));
    }

    @Test
    void writeToolsShouldRequireAConfirmationCardInsteadOfProseConfirmation() {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));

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
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        when(conversationService.loadModelContext(any(), any()))
                .thenReturn(List.of(
                        AgentMessage.user("oldest-" + "旧".repeat(5000)),
                        AgentMessage.assistant("recent-" + "新".repeat(5000)),
                        AgentMessage.user("latest-" + "近".repeat(5000))));

        agentService.execute(1L, "current question", null, event -> {});

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<AgentMessage>> messagesCaptor = ArgumentCaptor.forClass(List.class);
        verify(aiClient).chatStream(messagesCaptor.capture(), any(), any());
        assertThat(messagesCaptor.getValue())
                .extracting(AgentMessage::getContent)
                .noneMatch(content -> content != null && content.startsWith("oldest-"))
                .anyMatch(content -> "current question".equals(content));
    }

    @Test
    void executeShouldCompactOversizedCurrentQuestionBeforeCallingModel() {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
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
    void executeShouldContinueBeyondEightRoundsAndReuseIdenticalRead() throws Exception {
        java.util.concurrent.atomic.AtomicInteger rounds = new java.util.concurrent.atomic.AtomicInteger();
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2),
                        rounds.incrementAndGet() <= 12 ? toolCall("search_notes", "{\"query\":\"roadmap\"}") : "done"));
        when(noteSearchService.searchReferences(eq("roadmap"), eq(1L), anyInt()))
                .thenReturn(List.of());
        List<AgentEvent> events = new ArrayList<>();

        agentService.execute(1L, "keep searching", null, events::add);

        verify(aiClient, times(13)).chatStream(any(), any(), any());
        verify(noteSearchService, times(1)).searchReferences("roadmap", 1L, 5);
        verify(conversationService).completeAssistant(eq(102L), eq("done"), any(String.class));
        assertThat(events).noneMatch(event -> "error".equals(event.type()));
    }

    @Test
    void cancellationShouldStopAnOpenEndedToolLoop() {
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger rounds = new java.util.concurrent.atomic.AtomicInteger();
        when(aiClient.chatStream(any(), any(), any())).thenAnswer(invocation -> {
            if (rounds.incrementAndGet() == 10) cancelled.set(true);
            return toolCall("search_notes", "{\"query\":\"roadmap\"}");
        });

        assertThatThrownBy(() -> agentService.execute(1L, "search", 88L, null, null, cancelled, event -> {}))
                .isInstanceOf(java.util.concurrent.CancellationException.class);
        verify(agentRunService).transitionStatus(500L, AgentRunService.STATUS_CANCELLED, "生成已停止。");
        verify(agentRunService).releaseRunLock(88L, 500L);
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
        when(pendingActions.claim(1L, actionId)).thenReturn(action);
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .title("Original title")
                        .contentMd("old body")
                        .parentId(3L)
                        .sortOrder(4)
                        .pinned(true)
                        .version(7L)
                        .tags(List.of(TagResponse.builder().id(11L).name("Java").build()))
                        .build());

        AgentActionApproveResponse response = agentService.approveAction(1L, actionId);

        ArgumentCaptor<UpdateNoteRequest> requestCaptor = ArgumentCaptor.forClass(UpdateNoteRequest.class);
        verify(noteService).updateNote(eq(100L), requestCaptor.capture());
        verify(pendingActions).resolvePersisted(1L, action, "approved");
        assertThat(response.getNoteId()).isEqualTo(100L);
        UpdateNoteRequest request = requestCaptor.getValue();
        assertThat(request.getTitle()).isEqualTo("Original title");
        assertThat(request.getContentMd()).isEqualTo("new body");
        assertThat(request.getParentId()).isEqualTo(3L);
        assertThat(request.getSortOrder()).isEqualTo(4);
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
        when(pendingActions.claim(1L, actionId)).thenReturn(action);
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .version(7L)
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
    void approveActionShouldExecuteOnlyWhileItHoldsTheClaim() {
        String actionId = "action-once";
        AgentPendingAction action = AgentPendingAction.builder()
                .actionId(actionId)
                .userId(1L)
                .type("create_note")
                .title("Created once")
                .contentMd("body")
                .build();
        when(pendingActions.claim(1L, actionId)).thenReturn(action).thenReturn(null);
        when(noteService.createNote(any())).thenReturn(200L);

        agentService.approveAction(1L, actionId);

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("expired or not found");
        verify(noteService, times(1)).createNote(any());
    }

    @Test
    void approveActionShouldRestoreClaimWhenWriteFails() {
        String actionId = "action-retry";
        AgentPendingAction action = AgentPendingAction.builder()
                .actionId(actionId)
                .userId(1L)
                .type("create_note")
                .title("Retry later")
                .contentMd("body")
                .build();
        when(pendingActions.claim(1L, actionId)).thenReturn(action);
        when(noteService.createNote(any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThatThrownBy(() -> agentService.approveAction(1L, actionId)).isInstanceOf(IllegalStateException.class);

        verify(pendingActions).restore(action);
        verify(pendingActions, never()).resolvePersisted(any(), any(), any());
    }

    @Test
    void oldProposalMustNotOverwriteNoteEditedAfterToolRead() {
        var proposal = AgentPendingAction.builder()
                .actionId("stale")
                .userId(1L)
                .type("update_note")
                .noteId(100L)
                .expectedVersion(7L)
                .contentMd("AI content")
                .build();
        when(pendingActions.claim(1L, "stale")).thenReturn(proposal);
        when(noteService.getFreshNoteDetail(100L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(100L)
                        .version(8L)
                        .contentMd("User edit")
                        .build());
        assertThatThrownBy(() -> agentService.approveAction(1L, "stale")).isInstanceOf(BusinessException.class);
        verify(noteService, never()).updateNote(any(), any());
    }

    @Test
    void updateWithoutPriorReadMustNotCreateProposal() throws Exception {
        when(aiClient.chatStream(any(), any(), any()))
                .thenAnswer(invocation -> emitStreamAnswer(
                        invocation.getArgument(2), toolCall("update_note", "{\"note_id\":100,\"content\":\"new\"}")))
                .thenAnswer(invocation -> emitStreamAnswer(invocation.getArgument(2), "done"));
        List<AgentEvent> events = new ArrayList<>();
        agentService.execute(1L, "edit", null, events::add);
        assertThat(events).noneMatch(event -> "action_request".equals(event.type()));
        verify(pendingActions, never()).save(any());
    }

    @Test
    void evidenceMustComeFromFittedTextAndKeepInvalidReferencesNoninteractive() throws Exception {
        var note = NoteDetailResponse.builder()
                .id(42L)
                .version(3L)
                .title("Evidence")
                .contentMd("alpha😀omega")
                .build();
        var ledger = new AgentEvidenceLedger(500L, objectMapper);
        String id = ledger.register(note, 0, note.getContentMd());
        ledger.observe(List.of(AgentMessage.user("[" + id + "]\nNote content: alpha😀omega")));
        assertThat(ledger.snapshots()).isEmpty();
        ledger.observe(List.of(
                AgentMessage.tool("read", "get_note_content", "[" + id + "]\nNote content: alpha\n...[truncated]")));
        assertThat(ledger.snapshots()).hasSize(1);
        assertThat(ledger.snapshots().get(0).get("excerpt")).isEqualTo("alpha");
        assertThat(ledger.snapshots().get(0).get("endOffset")).isEqualTo(5);
        assertThat(ledger.validate("Known [" + id + "] unknown [E500_999]"))
                .contains("[" + id + "]", "引用未核验")
                .doesNotContain("[E500_999]");
        String metadata = objectMapper.writeValueAsString(Map.of(
                "references",
                ledger.references(),
                "evidenceSnapshots",
                ledger.snapshots(),
                "tools",
                List.of(Map.of("input", "raw input", "output", "private body"))));
        assertThat(AgentEvidenceService.publicMetadata(metadata, objectMapper))
                .contains(id)
                .doesNotContain("private body", "raw input", "evidenceSnapshots", "alpha");
        AgentRunMetadata progress = new AgentRunMetadata();
        var bad = List.of(AgentToolCall.request("r", "get_note_content", "{}")
                .withResult("Tool execution error: Invalid note_id"));
        assertThat(progress.blockedRound(bad)).isFalse();
        assertThat(progress.blockedRound(bad)).isFalse();
        assertThat(progress.blockedRound(bad)).isTrue();
        var review = List.of(AgentToolCall.request("review", "get_task_result", "{\"step\":1}")
                .withResult("same evidence"));
        assertThat(progress.blockedRound(review)).isFalse();
    }

    @Test
    void evidenceAccessMustRecheckOwnershipVersionAndRetention() throws Exception {
        var runs = mock(com.natsu.lightbox.mapper.AgentRunMapper.class);
        var conversations = mock(com.natsu.lightbox.mapper.AgentConversationMapper.class);
        var messages = mock(com.natsu.lightbox.mapper.AgentMessageMapper.class);
        var notes = mock(com.natsu.lightbox.mapper.NoteMapper.class);
        var service = new AgentEvidenceService(runs, conversations, messages, notes, objectMapper);
        var run = new AgentRunEntity();
        run.setId(500L);
        run.setUserId(1L);
        run.setConversationId(88L);
        run.setAssistantMessageId(102L);
        var conversation = new AgentConversationEntity();
        conversation.setId(88L);
        conversation.setUserId(1L);
        var message = new com.natsu.lightbox.entity.AgentMessageEntity();
        message.setId(102L);
        message.setConversationId(88L);
        var source = new com.natsu.lightbox.entity.NoteEntity();
        source.setId(42L);
        source.setUserId(1L);
        source.setVersion(3L);
        source.setContentMd("evidence😀");
        var ledger = new AgentEvidenceLedger(500L, objectMapper);
        String id = ledger.register(
                NoteDetailResponse.builder()
                        .id(42L)
                        .version(3L)
                        .title("Private title")
                        .contentMd(source.getContentMd())
                        .build(),
                0,
                source.getContentMd());
        ledger.observe(List.of(
                AgentMessage.tool("read", "get_note_content", "[" + id + "]\nNote content: " + source.getContentMd())));
        var metadata = objectMapper.valueToTree(Map.of("evidenceSnapshots", ledger.snapshots()));
        message.setMetadataJson(metadata.toString());
        when(runs.selectById(500L)).thenReturn(run);
        when(conversations.selectById(88L)).thenReturn(conversation);
        when(messages.selectById(102L)).thenReturn(message);
        when(notes.selectById(42L)).thenReturn(source);
        assertThat(service.getCitation(1L, 500L, id))
                .containsEntry("locatorStatus", "current")
                .containsEntry("excerpt", "evidence😀");
        source.setVersion(4L);
        assertThat(service.getCitation(1L, 500L, id)).containsEntry("locatorStatus", "stale");
        source.setDeletedAt(java.time.LocalDateTime.now());
        assertThat(service.getCitation(1L, 500L, id))
                .containsEntry("locatorStatus", "unavailable")
                .doesNotContainKeys("title", "excerpt", "contentHash");
        source.setDeletedAt(null);
        source.setUserId(2L);
        assertThat(service.getCitation(1L, 500L, id)).containsEntry("locatorStatus", "unavailable");
        source.setUserId(1L);
        ((com.fasterxml.jackson.databind.node.ObjectNode)
                        metadata.path("evidenceSnapshots").get(0))
                .put("expiresAt", "2000-01-01T00:00:00Z");
        message.setMetadataJson(metadata.toString());
        assertThat(service.getCitation(1L, 500L, id))
                .containsEntry("locatorStatus", "expired")
                .doesNotContainKeys("title", "excerpt");
        assertThatThrownBy(() -> service.getCitation(2L, 500L, id)).isInstanceOf(BusinessException.class);
    }

    private String toolCall(String name, String arguments) {
        try {
            return objectMapper.writeValueAsString(java.util.Map.of(
                    "tool_calls",
                    List.of(java.util.Map.of(
                            "id",
                            "call-1",
                            "function",
                            java.util.Map.of(
                                    "name", name,
                                    "arguments", arguments)))));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Each entry is {id, name, arguments}; the model may ask for several in one message. */
    private String toolCalls(List<List<String>> calls) {
        List<Map<String, Object>> payload = new ArrayList<>();
        for (List<String> call : calls) {
            payload.add(java.util.Map.of(
                    "id", call.get(0), "function", java.util.Map.of("name", call.get(1), "arguments", call.get(2))));
        }
        try {
            return objectMapper.writeValueAsString(java.util.Map.of("tool_calls", payload));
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
