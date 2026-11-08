package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.mapper.NoteMapper;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentTaskProgressTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AiProperties properties = new AiProperties();
    private final AgentContextBudget budget = new AgentContextBudget(properties);

    @Test
    void pagedTextShouldReconstructChineseAndEmojiWithoutLoss() {
        properties.getContext().setMaxToolResultTokens(128);
        String source = "会议证据😀下一页\n".repeat(200);
        StringBuilder received = new StringBuilder();
        int offset = 0;
        while (true) {
            String page = AgentTextPage.render(source, offset, "Note [7] version=3", budget);
            assertThat(budget.estimateTokens(page)).isLessThanOrEqualTo(128);
            received.append(page.substring(page.indexOf("\nNote content: ") + 15));
            String next = page.split("next_offset=")[1].split(" ")[0];
            if (next.equals("null")) break;
            int newOffset = Integer.parseInt(next);
            assertThat(newOffset).isGreaterThan(offset);
            offset = newOffset;
        }
        assertThat(received.toString()).isEqualTo(source);
    }

    @Test
    void parallelReadBatchShouldFitWithoutLosingRecoverableEvidence() {
        AgentRunMetadata metadata = new AgentRunMetadata();
        AgentMessage question = AgentMessage.user("Summarize 40 notes");
        List<AgentToolCall> calls = new ArrayList<>();
        for (int i = 1; i <= 40; i++)
            calls.add(AgentToolCall.request("c" + i, "get_note_content", "{\"note_id\":" + i + "}"));
        List<AgentMessage> messages = new ArrayList<>(
                List.of(AgentMessage.system("system"), question, AgentMessage.assistantWithToolCalls(calls)));
        for (int i = 1; i <= 40; i++) {
            String result = "Note [" + i + "] " + "证据".repeat(2000);
            metadata.readPage(
                    (long) i,
                    "Note [" + i
                            + "] version=0 offset=0 next_offset=null has_more=false total_chars=4000\nNote content: "
                            + result);
            metadata.addToolStep("c" + i, "get_note_content", "{}", result);
            messages.add(AgentMessage.tool("c" + i, "get_note_content", result));
        }
        List<AgentMessage> fitted = budget.fitRequestBudget(messages, question, null, metadata.workingMemory(budget));
        assertThat(fitted.stream().filter(m -> "tool".equals(m.getRole())).count())
                .isEqualTo(40);
        assertThat(fitted.stream()
                        .mapToInt(m -> budget.estimateTokens(m.getContent()) + 12)
                        .sum())
                .isLessThan(10800);
        assertThat(metadata.toolResult(1)).hasSize("Note [1] ".length() + 4000);
    }

    @Test
    void workingMemoryShouldTrailTheRequestSoRoundsShareOneCacheablePrefix() {
        AgentRunMetadata metadata = new AgentRunMetadata();
        AgentMessage question = AgentMessage.user("summarize");
        AgentMessage toolCall = AgentMessage.assistantWithToolCalls(
                List.of(AgentToolCall.request("c1", "get_note_content", "{\"note_id\":1}")));
        AgentMessage toolResult = AgentMessage.tool("c1", "get_note_content", "Note [1] body");
        List<AgentMessage> messages =
                new ArrayList<>(List.of(AgentMessage.system("system"), question, toolCall, toolResult));
        metadata.addToolStep("c1", "get_note_content", "{\"note_id\":1}", "Note [1] body");

        List<AgentMessage> withoutMemory = budget.fitRequestBudget(messages, question, null, null);
        List<AgentMessage> withMemory =
                budget.fitRequestBudget(messages, question, null, metadata.workingMemory(budget));

        assertThat(withMemory.get(withMemory.size() - 1).getContent()).startsWith("Task working memory");
        // Providers cache by unchanged prefix: everything before the memory must be
        // byte-identical to the previous round's request.
        assertThat(withMemory.subList(0, withoutMemory.size())).containsExactlyElementsOf(withoutMemory);
    }

    @Test
    void workingMemoryShouldNotDisplaceTheNewestToolExchangeWhenBudgetIsTight() {
        AgentRunMetadata metadata = new AgentRunMetadata();
        AgentMessage question = AgentMessage.user("summarize");
        List<AgentMessage> messages = new ArrayList<>(List.of(AgentMessage.system("system"), question));
        List<AgentToolCall> calls = new ArrayList<>();
        for (int i = 1; i <= 6; i++)
            calls.add(AgentToolCall.request("c" + i, "get_note_content", "{\"note_id\":" + i + "}"));
        messages.add(AgentMessage.assistantWithToolCalls(calls));
        for (int i = 1; i <= 6; i++) {
            String body = "older evidence " + "x".repeat(14000);
            messages.add(AgentMessage.tool("c" + i, "get_note_content", body));
            metadata.addToolStep("c" + i, "get_note_content", "{}", body);
        }
        messages.add(AgentMessage.assistantWithToolCalls(
                List.of(AgentToolCall.request("latest", "get_note_content", "{\"note_id\":9}"))));
        messages.add(AgentMessage.tool("latest", "get_note_content", "newest evidence"));

        List<AgentMessage> fitted = budget.fitRequestBudget(messages, question, null, metadata.workingMemory(budget));

        assertThat(fitted.stream().map(AgentMessage::getContent)).contains("newest evidence");
        assertThat(fitted.get(fitted.size() - 1).getContent()).startsWith("Task working memory");
        assertThat(fitted.get(fitted.size() - 2).getContent()).isEqualTo("newest evidence");
        assertThat(fitted.stream()
                        .filter(message -> "tool".equals(message.getRole()))
                        .count())
                .isLessThan(7);
    }

    @Test
    void automaticLedgerShouldTrackUniqueListingsAndActualContiguousReadCoverage() {
        AgentRunMetadata metadata = new AgentRunMetadata();
        metadata.listed("meetings", List.of(7L, 8L), true, "next");
        metadata.listed("meetings", List.of(8L, 9L), false, null);
        metadata.readPage(
                7L, "Note [7] version=0 offset=50 next_offset=null has_more=false total_chars=100\nNote content: tail");
        metadata.readPage(
                8L, "Note [8] version=0 offset=0 next_offset=null has_more=false total_chars=100\nNote content: full");
        metadata.addToolStep("one", "get_note_content", "{\"note_id\":8}", "full");
        metadata.cacheRead("read8", "full");
        metadata.cachedRead("read8");
        String memory = metadata.workingMemory(budget).getContent();
        assertThat(memory)
                .contains(
                        "unique_listed=3",
                        "unread=2",
                        "fully read=1",
                        "[7] next_offset=0",
                        "[8] COMPLETE",
                        "Repeated read");
        metadata.readPage(
                7L, "Note [7] version=0 offset=0 next_offset=50 has_more=true total_chars=100\nNote content: first");
        assertThat(metadata.workingMemory(budget).getContent()).contains("fully read=2", "unread=1", "[7] COMPLETE");
    }

    @Test
    void evidenceToolShouldRecoverOldResultsInPagesAndRejectOversizedCheckpoints() {
        properties.getContext().setMaxToolResultTokens(128);
        AgentRunMetadata metadata = new AgentRunMetadata();
        String original = "引用证据😀\n".repeat(300);
        metadata.addToolStep("old", "get_note_content", "{\"note_id\":7}", original);
        AgentToolExecutor executor = new AgentToolExecutor(
                mock(NoteSearchService.class),
                mock(NoteService.class),
                mock(AgentPendingActionService.class),
                budget,
                json,
                mock(AgentNoteBrowser.class));
        StringBuilder recovered = new StringBuilder();
        int offset = 0;
        while (true) {
            String page = executor.executeTool(
                    AgentToolCall.request("recover", "get_task_result", "{\"step\":1,\"offset\":" + offset + "}"),
                    1L,
                    event -> {},
                    metadata,
                    null);
            assertThat(budget.estimateTokens(page)).isLessThanOrEqualTo(128);
            recovered.append(page.substring(page.indexOf("\nNote content: ") + 15));
            String next = page.split("next_offset=")[1].split(" ")[0];
            if (next.equals("null")) break;
            offset = Integer.parseInt(next);
        }
        assertThat(recovered.toString()).isEqualTo(original);
        String invalid = executor.executeTool(
                AgentToolCall.request(
                        "progress", "save_task_progress", "{\"progress\":\"" + "过长摘要".repeat(300) + "\"}"),
                1L,
                event -> {},
                metadata,
                null);
        assertThat(invalid).startsWith("Tool execution error");
        assertThat(metadata.workingMemory(budget).getContent()).contains("No checkpoint saved yet");
    }

    @Test
    void taskMemoryAndExactEvidenceShouldSurviveContextTrimming() {
        AgentRunMetadata metadata = new AgentRunMetadata();
        AgentMessage question = AgentMessage.user("Summarize source 7");
        List<AgentMessage> messages = new ArrayList<>(List.of(AgentMessage.system("system"), question));
        metadata.checkpoint(
                "Scope: source [7]. Confirmed: invoice was rejected [7] offset=0. Unread: offset=900. Next: read remaining pages.");
        for (int i = 1; i <= 16; i++) {
            String evidence = "source-" + i + "证据".repeat(2000);
            metadata.addToolStep("call-" + i, "get_note_content", "{\"note_id\":7}", evidence);
            messages.add(AgentMessage.assistantWithToolCalls(
                    List.of(AgentToolCall.request("call-" + i, "get_note_content", "{}"))));
            messages.add(AgentMessage.tool("call-" + i, "get_note_content", evidence));
        }
        List<AgentMessage> request = budget.fitRequestBudget(messages, question, null, metadata.workingMemory(budget));
        assertThat(request)
                .anyMatch(m -> m.getContent() != null
                        && m.getContent().contains("invoice was rejected [7]")
                        && m.getContent().contains("Unread: offset=900"));
        assertThat(request)
                .noneMatch(m -> m.getContent() != null && m.getContent().startsWith("source-1证据"));
        assertThat(metadata.toolResult(1)).startsWith("source-1证据");
        assertThat(metadata.stepDirectory()).contains("1 get_note_content", "16 get_note_content");
    }

    @Test
    void listingShouldReturnContinuationAtTheLastActuallyRenderedRow() throws Exception {
        properties.getContext().setMaxToolResultTokens(500);
        AgentNoteBrowser browser = mock(AgentNoteBrowser.class);
        List<NoteEntity> notes = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            NoteEntity note = new NoteEntity();
            note.setId(i);
            note.setTitle("2025-08-25 会议纪要" + "很长的会议标题".repeat(16));
            notes.add(note);
        }
        AgentNoteBrowser.Page page = new AgentNoteBrowser.Page(notes, false, "scope");
        when(browser.list(1L, 7L, null, null, null, null, 20)).thenReturn(page);
        when(browser.cursor(eq(page), any()))
                .thenAnswer(invocation -> "cursor-" + ((NoteEntity) invocation.getArgument(1)).getId());
        AgentToolExecutor executor = new AgentToolExecutor(
                mock(NoteSearchService.class),
                mock(NoteService.class),
                mock(AgentPendingActionService.class),
                budget,
                json,
                browser);
        String result = executor.executeTool(
                AgentToolCall.request("c", "list_notes", "{\"parent_note_id\":7}"),
                1L,
                e -> {},
                new AgentRunMetadata(),
                null);
        var data = json.readTree(result);
        int size = data.path("notes").size();
        assertThat(size).isBetween(1, 19);
        assertThat(data.path("has_more").asBoolean()).isTrue();
        assertThat(data.path("next_cursor").asText()).isEqualTo("cursor-" + size);
        assertThat(budget.estimateTokens(result)).isLessThanOrEqualTo(500);
    }

    @Test
    void notePagesShouldKeepOneVersionAndCanonicalReadCacheShouldAvoidDuplicateQueries() {
        properties.getContext().setMaxToolResultTokens(128);
        NoteService notes = mock(NoteService.class);
        when(notes.getFreshNoteDetail(7L))
                .thenReturn(NoteDetailResponse.builder()
                        .id(7L)
                        .version(3L)
                        .title("Source")
                        .contentMd("原文😀".repeat(500))
                        .build());
        AgentToolExecutor executor = new AgentToolExecutor(
                mock(NoteSearchService.class),
                notes,
                mock(AgentPendingActionService.class),
                budget,
                json,
                mock(AgentNoteBrowser.class));
        AgentRunMetadata metadata = new AgentRunMetadata();
        String first = executor.executeTool(
                AgentToolCall.request("c1", "get_note_content", "{\"note_id\":7,\"offset\":0}"),
                1L,
                e -> {},
                metadata,
                null);
        String repeat = executor.executeTool(
                AgentToolCall.request("c2", "get_note_content", "{\"offset\":0,\"note_id\":7}"),
                1L,
                e -> {},
                metadata,
                null);
        int next = Integer.parseInt(first.split("next_offset=")[1].split(" ")[0]);
        String second = executor.executeTool(
                AgentToolCall.request("c3", "get_note_content", "{\"note_id\":7,\"offset\":" + next + "}"),
                1L,
                e -> {},
                metadata,
                null);
        assertThat(repeat).isEqualTo(first);
        assertThat(second).contains("version=3", "offset=" + next);
        verify(notes, times(1)).getFreshNoteDetail(7L);
    }

    @Test
    void browserShouldUseOwnedKeysetPagesAndExplicitTitleDates() throws Exception {
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                NoteEntity.class);
        NoteMapper mapper = mock(NoteMapper.class);
        AgentNoteBrowser browser = new AgentNoteBrowser(mapper, json);
        NoteEntity one = new NoteEntity();
        one.setId(9L);
        one.setTitle("2025-08-25 Meeting");
        NoteEntity two = new NoteEntity();
        two.setId(8L);
        two.setTitle("2025-08-25 Meeting");
        NoteEntity three = new NoteEntity();
        three.setId(7L);
        three.setTitle("2025-08-24 Meeting");
        when(mapper.selectList(any())).thenReturn(List.of(one, two, three)).thenReturn(List.of(three));
        var first = browser.list(1L, null, "Meeting%_!", "2025-08-01", "2025-08-31", null, 2);
        assertThat(first.hasMore()).isTrue();
        assertThat(first.notes()).extracting(NoteEntity::getId).containsExactly(9L, 8L);
        String cursor = browser.cursor(first, two);
        var second = browser.list(1L, null, "Meeting%_!", "2025-08-01", "2025-08-31", cursor, 2);
        assertThat(second.hasMore()).isFalse();
        assertThat(second.notes()).extracting(NoteEntity::getId).containsExactly(7L);
        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<NoteEntity>>
                queries = org.mockito.ArgumentCaptor.forClass(
                        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper.class);
        verify(mapper, times(2)).selectList(queries.capture());
        var query = queries.getAllValues().get(1);
        String sql = query.getSqlSegment();
        assertThat(sql)
                .contains(
                        "user_id =",
                        "deleted_at IS NULL",
                        "title REGEXP",
                        "title <",
                        "id <",
                        "ORDER BY title DESC,id DESC",
                        "LIMIT 3");
        assertThat(query.getParamNameValuePairs().values()).contains(1L, 8L, "%Meeting!%!_!!%", "2025-09-01");
        assertThat(sql).doesNotContain("updated_at", "created_at");
    }

    @Test
    void browserShouldRejectForeignParentsAndCrossScopeCursors() throws Exception {
        NoteMapper mapper = mock(NoteMapper.class);
        AgentNoteBrowser browser = new AgentNoteBrowser(mapper, json);
        NoteEntity foreign = new NoteEntity();
        foreign.setId(7L);
        foreign.setUserId(2L);
        when(mapper.selectById(7L)).thenReturn(foreign);
        assertThatThrownBy(() -> browser.list(1L, 7L, null, null, null, null, 20))
                .hasMessageContaining("does not exist");
        foreign.setTitle("2025-08-25");
        String cursor = browser.cursor(new AgentNoteBrowser.Page(List.of(), false, "different-scope"), foreign);
        assertThatThrownBy(() -> browser.list(1L, null, null, null, null, cursor, 20))
                .hasMessageContaining("scope");
    }
}
