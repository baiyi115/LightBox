package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentNoteBatchTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AiProperties properties = new AiProperties();
    private final AgentContextBudget budget = new AgentContextBudget(properties);
    private final NoteService notes = mock(NoteService.class);
    private final AgentRunMetadata metadata = new AgentRunMetadata();
    private final List<AgentEvent> events = new ArrayList<>();
    private final AgentToolExecutor executor = new AgentToolExecutor(
            mock(NoteSearchService.class),
            notes,
            mock(AgentPendingActionService.class),
            budget,
            json,
            mock(AgentNoteBrowser.class));

    private NoteDetailResponse source(long id, long version, String content) {
        return NoteDetailResponse.builder()
                .id(id)
                .version(version)
                .title("Source " + id)
                .contentMd(content)
                .build();
    }

    private String execute(String id, String args) {
        String result = executor.executeTool(
                AgentToolCall.request(id, "read_notes_batch", args), 1L, events::add, metadata, null);
        metadata.addToolStep(id, "read_notes_batch", args, result);
        return result;
    }

    private JsonNode rows(String id, String args) throws Exception {
        String result = execute(id, args);
        assertThat(budget.estimateTokens(result)).isLessThanOrEqualTo(budget.maxToolResultTokens());
        return json.readTree(result).path("notes");
    }

    @Test
    void oneCallReturnsMultipleExplicitSourcesAndVersionedCoverageInRequestOrder() throws Exception {
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 4, "第二篇完整证据😀"));
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 7, "第一篇完整证据"));
        JsonNode rows = rows("batch", "{\"notes\":[{\"note_id\":2},{\"note_id\":1}]}");
        assertThat(rows.get(0).path("note_id").asLong()).isEqualTo(2);
        assertThat(rows.get(0).path("content").asText()).isEqualTo("第二篇完整证据😀");
        assertThat(rows.get(1).path("content").asText()).isEqualTo("第一篇完整证据");
        assertThat(rows.get(0).path("has_more").asBoolean()).isFalse();
        assertThat(rows.get(0).path("next_offset").isNull()).isTrue();
        JsonNode coverage = json.valueToTree(metadata.asMap()).path("read_coverage");
        assertThat(coverage.get(0).path("version").asLong()).isEqualTo(4);
        assertThat(coverage.get(0).path("complete").asBoolean()).isTrue();
        assertThat(coverage.get(1).path("evidence_steps").get(0).asInt()).isEqualTo(1);
        assertThat(metadata.toolResult(1)).contains("第二篇完整证据😀", "第一篇完整证据");
        assertThat(metadata.workingMemory(budget).getContent()).contains("fully read=2", "NOT necessarily still");
        verify(notes, times(2)).getFreshNoteDetail(anyLong());
    }

    @Test
    void oneSharedEnvelopeBudgetPagesWithoutDroppingSourcesOrSplittingEmoji() throws Exception {
        properties.getContext().setMaxToolResultTokens(320);
        String first = "逐项取证😀\"\\\n".repeat(150);
        String second = "Another source😀 with \\ escapes and \"quotes\"\n".repeat(100);
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 2, first));
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 3, second));
        int[] offsets = {0, 0};
        StringBuilder[] received = {new StringBuilder(), new StringBuilder()};
        boolean[] done = {false, false};
        for (int round = 0; round < 300 && !(done[0] && done[1]); round++) {
            List<java.util.Map<String, Object>> requests = new ArrayList<>();
            for (int i = 0; i < 2; i++)
                if (!done[i]) requests.add(java.util.Map.of("note_id", i + 1, "offset", offsets[i]));
            JsonNode rows = rows("page-" + round, json.writeValueAsString(java.util.Map.of("notes", requests)));
            boolean advanced = false;
            for (JsonNode row : rows) {
                int i = row.path("note_id").asInt() - 1;
                assertThat(row.path("offset").asInt()).isEqualTo(offsets[i]);
                String content = row.path("content").asText();
                if (!content.isEmpty()) {
                    assertThat(Character.isLowSurrogate(content.charAt(0))).isFalse();
                    assertThat(Character.isHighSurrogate(content.charAt(content.length() - 1)))
                            .isFalse();
                    advanced = true;
                }
                received[i].append(content);
                done[i] = !row.path("has_more").asBoolean();
                if (!done[i]) offsets[i] = row.path("next_offset").asInt();
            }
            assertThat(advanced).isTrue();
        }
        assertThat(done).containsOnly(true);
        assertThat(received[0].toString()).isEqualTo(first);
        assertThat(received[1].toString()).isEqualTo(second);
        assertThat(metadata.workingMemory(budget).getContent()).contains("fully read=2");
    }

    @Test
    void unusedShortSourceShareIsRedistributedToLongSource() throws Exception {
        properties.getContext().setMaxToolResultTokens(420);
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 1, "证据".repeat(1500)));
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 1, "短"));
        JsonNode result = rows("fair", "{\"notes\":[{\"note_id\":1},{\"note_id\":2}]}");
        assertThat(result.get(0).path("content").asText().length()).isGreaterThan(150);
        assertThat(result.get(1).path("content").asText()).isEqualTo("短");
        assertThat(result.get(0).path("has_more").asBoolean()).isTrue();
        assertThat(result.get(1).path("has_more").asBoolean()).isFalse();
    }

    @Test
    void failuresAreIsolatedSanitizedAndRetriedWithoutPoisoningSuccessfulSnapshots() throws Exception {
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 5, "good source"));
        when(notes.getFreshNoteDetail(2L))
                .thenThrow(new IllegalStateException("secret database detail"))
                .thenReturn(source(2, 8, "recovered source"));
        String args = "{\"notes\":[{\"note_id\":1},{\"note_id\":2}]}";
        JsonNode first = rows("first", args);
        assertThat(first.get(0).path("status").asText()).isEqualTo("read");
        assertThat(first.get(1).toString()).doesNotContain("secret", "version", "content");
        assertThat(first.get(1).path("status").asText()).isEqualTo("unavailable");
        assertThat(json.valueToTree(metadata.asMap()).path("read_coverage").size())
                .isEqualTo(1);
        JsonNode second = rows("retry", args);
        assertThat(second.get(1).path("content").asText()).isEqualTo("recovered source");
        verify(notes, times(2)).getFreshNoteDetail(2L);
    }

    @Test
    void continuationUsesPinnedVersionButRechecksAccessEvenForIdenticalBatch() throws Exception {
        properties.getContext().setMaxToolResultTokens(180);
        String original = "版本三😀".repeat(300);
        when(notes.getFreshNoteDetail(1L))
                .thenReturn(source(1, 3, original), source(1, 4, "changed"))
                .thenThrow(new IllegalStateException("deleted or inaccessible"));
        JsonNode first = rows("one", "{\"notes\":[{\"note_id\":1}]}");
        int next = first.get(0).path("next_offset").asInt();
        assertThat(next).isPositive();
        JsonNode second = rows("two", "{\"notes\":[{\"note_id\":1,\"offset\":" + next + "}]}");
        assertThat(second.get(0).path("version").asLong()).isEqualTo(3);
        assertThat(second.get(0).path("content").asText())
                .isEqualTo(original.substring(
                        next, second.get(0).path("next_offset").asInt()));
        JsonNode inaccessible = rows("three", "{\"notes\":[{\"note_id\":1}]}");
        assertThat(inaccessible.get(0).path("status").asText()).isEqualTo("unavailable");
        assertThat(inaccessible.get(0).has("content")).isFalse();
        verify(notes, times(3)).getFreshNoteDetail(1L);
    }

    @Test
    void tailDoesNotImplyFullCoverageAndVersionChangesCannotMergeRanges() throws Exception {
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 3, "head-tail"));
        rows("tail", "{\"notes\":[{\"note_id\":1,\"offset\":5}]}");
        assertThat(metadata.workingMemory(budget).getContent()).contains("fully read=0", "[1] next_offset=0");
        metadata.readRange(1L, 4L, 0, 5, 9, "new-version");
        metadata.addToolStep("new-version", "read_notes_batch", "{}", "version 4 head");
        JsonNode entry =
                json.valueToTree(metadata.asMap()).path("read_coverage").get(0);
        assertThat(entry.path("version").asLong()).isEqualTo(4);
        assertThat(entry.path("complete").asBoolean()).isFalse();
        assertThat(entry.path("covered_until").asInt()).isEqualTo(5);
        assertThat(entry.path("evidence_steps").get(0).asInt()).isEqualTo(2);
    }

    @Test
    void invalidOffsetIsPerItemAndDoesNotCreateSnapshotOrEvidence() throws Exception {
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 3, "😀"));
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 1, ""));
        JsonNode rows = rows("bad-offset", "{\"notes\":[{\"note_id\":1,\"offset\":1},{\"note_id\":2}]}");
        assertThat(rows.get(0).path("status").asText()).isEqualTo("invalid_offset");
        assertThat(metadata.readNote(1L)).isNull();
        assertThat(rows.get(1).path("has_more").asBoolean()).isFalse();
        assertThat(metadata.workingMemory(budget).getContent()).contains("fully read=1");
    }

    @Test
    void oversizedMetadataFailsWithoutClaimingAnyCoverage() {
        properties.getContext().setMaxToolResultTokens(128);
        for (long id = 1; id <= 8; id++) when(notes.getFreshNoteDetail(id)).thenReturn(source(id, 1, "body"));
        String args = "{\"notes\":["
                + java.util.stream.LongStream.rangeClosed(1, 8)
                        .mapToObj(id -> "{\"note_id\":" + id + "}")
                        .collect(java.util.stream.Collectors.joining(","))
                + "]}";
        assertThat(execute("too-small", args)).startsWith("Tool execution error: Tool budget too small");
        assertThat(json.valueToTree(metadata.asMap()).path("read_coverage").size())
                .isZero();
        assertThat(events).isEmpty();
        assertThat(metadata.readNote(1L)).isNull();
    }

    @Test
    void realNoteServiceBuildsOwnedActiveQueriesForEveryBatchItem() throws Exception {
        var mapper = mock(com.natsu.lightbox.mapper.NoteMapper.class);
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(
                        new com.baomidou.mybatisplus.core.MybatisConfiguration(), ""),
                com.natsu.lightbox.entity.NoteEntity.class);
        var owned = new com.natsu.lightbox.entity.NoteEntity();
        owned.setId(101L);
        owned.setUserId(11L);
        owned.setVersion(1L);
        owned.setContentMd("owned evidence");
        when(mapper.selectOne(any())).thenAnswer(invocation -> {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<?> query = invocation.getArgument(0);
            assertThat(query.getSqlSegment()).contains("user_id =", "id =", "deleted_at IS NULL");
            var values = query.getParamNameValuePairs().values();
            assertThat(values).contains(11L);
            return values.contains(101L) ? owned : null;
        });
        var realService = new NoteService(
                mapper,
                null,
                mock(com.natsu.lightbox.service.TagService.class),
                null,
                null,
                mock(com.natsu.lightbox.service.NoteShareService.class),
                null,
                null,
                null,
                null,
                json);
        var guardedExecutor = new AgentToolExecutor(
                mock(NoteSearchService.class),
                realService,
                mock(AgentPendingActionService.class),
                budget,
                json,
                mock(AgentNoteBrowser.class));
        var user = new com.natsu.lightbox.entity.UserEntity();
        user.setId(11L);
        var login = new com.natsu.lightbox.security.LoginUser(user);
        org.springframework.security.core.context.SecurityContextHolder.getContext()
                .setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        login, null, login.getAuthorities()));
        try {
            String result = guardedExecutor.executeTool(
                    AgentToolCall.request(
                            "guard", "read_notes_batch", "{\"notes\":[{\"note_id\":101},{\"note_id\":202}]}"),
                    11L,
                    e -> {},
                    metadata,
                    null);
            var rows = json.readTree(result).path("notes");
            assertThat(rows.get(0).path("content").asText()).isEqualTo("owned evidence");
            assertThat(rows.get(1).path("status").asText()).isEqualTo("unavailable");
            verify(mapper, times(2)).selectOne(any());
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    @Test
    void coverageStepsBindToActualCallOrderRatherThanConcurrentExecutionCount() throws Exception {
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 1, "one"));
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 1, "two"));
        String args1 = "{\"notes\":[{\"note_id\":1}]}";
        String args2 = "{\"notes\":[{\"note_id\":2}]}";
        String result2 = executor.executeTool(
                AgentToolCall.request("b", "read_notes_batch", args2), 1L, e -> {}, metadata, null);
        String result1 = executor.executeTool(
                AgentToolCall.request("a", "read_notes_batch", args1), 1L, e -> {}, metadata, null);
        metadata.addToolStep("a", "read_notes_batch", args1, result1);
        metadata.addToolStep("b", "read_notes_batch", args2, result2);
        var coverage = json.valueToTree(metadata.asMap()).path("read_coverage");
        for (JsonNode item : coverage) {
            assertThat(item.path("evidence_steps").get(0).asInt())
                    .isEqualTo(item.path("note_id").asInt());
        }
    }

    @Test
    void deferredItemsRemainExplicitAndUncoveredUntilASmallerRetry() throws Exception {
        String title = "长标题".repeat(21) + "终";
        var skeleton = json.createObjectNode();
        skeleton.put("schema_version", 1);
        var entries = skeleton.putArray("notes");
        for (long id = 1; id <= 2; id++) {
            when(notes.getFreshNoteDetail(id))
                    .thenReturn(NoteDetailResponse.builder()
                            .id(id)
                            .version(1L)
                            .title(title)
                            .contentMd("\u0000".repeat(100))
                            .build());
            var row = entries.addObject();
            row.put("note_id", id);
            row.put("status", "deferred");
            row.put("title", title);
            row.put("version", 1);
            row.put("offset", 0);
            row.put("next_offset", 0);
            row.put("has_more", true);
            row.put("total_chars", 100);
            row.put("content", "");
        }
        properties.getContext().setMaxToolResultTokens(budget.estimateTokens(skeleton.toString()));
        var result = rows("tight", "{\"notes\":[{\"note_id\":1},{\"note_id\":2}]}");
        int deferred = 0;
        for (JsonNode item : result) {
            if (!"deferred".equals(item.path("status").asText())) continue;
            deferred++;
            long id = item.path("note_id").asLong();
            assertThat(item.path("content").asText()).isEmpty();
            assertThat(item.path("next_offset").asInt()).isZero();
            assertThat(item.path("has_more").asBoolean()).isTrue();
            assertThat(metadata.readNote(id)).isNull();
            JsonNode retry = rows("retry-" + id, "{\"notes\":[{\"note_id\":" + id + "}]}");
            assertThat(retry.get(0).path("status").asText()).isEqualTo("read");
            assertThat(retry.get(0).path("content").asText()).isNotEmpty();
        }
        assertThat(deferred).isPositive();
    }

    @Test
    void batchAndExistingSingleReadsReturnTheSameCompleteEvidenceWhenItFits() throws Exception {
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 2, "first source 😀"));
        when(notes.getFreshNoteDetail(2L)).thenReturn(source(2, 3, "第二来源证据"));
        AgentRunMetadata baseline = new AgentRunMetadata();
        List<String> before = new ArrayList<>();
        for (long id = 1; id <= 2; id++) {
            String page = executor.executeTool(
                    AgentToolCall.request("single-" + id, "get_note_content", "{\"note_id\":" + id + "}"),
                    1L,
                    e -> {},
                    baseline,
                    null);
            before.add(page.substring(page.indexOf("\nNote content: ") + 15));
        }
        var batch = rows("compare", "{\"notes\":[{\"note_id\":1},{\"note_id\":2}]}");
        assertThat(batch.get(0).path("content").asText()).isEqualTo(before.get(0));
        assertThat(batch.get(1).path("content").asText()).isEqualTo(before.get(1));
        assertThat(batch.get(0).path("has_more").asBoolean()).isFalse();
        assertThat(batch.get(1).path("has_more").asBoolean()).isFalse();
        // This is protocol equivalence on a fixed fixture, not a claim about LLM round savings.
    }

    @Test
    void singleFallbackCannotBypassRevokedBatchAccessOrItsOwnExactCache() throws Exception {
        properties.getContext().setMaxToolResultTokens(180);
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 3, "private evidence".repeat(300)));
        JsonNode batch = rows("first", "{\"notes\":[{\"note_id\":1}]}");
        String args =
                "{\"note_id\":1,\"offset\":" + batch.get(0).path("next_offset").asInt() + "}";
        String allowed = executor.executeTool(
                AgentToolCall.request("allowed", "get_note_content", args), 1L, e -> {}, metadata, null);
        assertThat(allowed).contains("version=3", "private evidence");
        doThrow(new com.natsu.lightbox.common.exception.BusinessException(
                        com.natsu.lightbox.common.ResultCode.NOT_FOUND, "Note does not exist"))
                .when(notes)
                .requireActiveNoteAccess(1L);
        String denied = executor.executeTool(
                AgentToolCall.request("denied", "get_note_content", args), 1L, e -> {}, metadata, null);
        assertThat(denied).startsWith("Tool execution error").doesNotContain("private evidence", "version=3");
        String unseen = executor.executeTool(
                AgentToolCall.request("unseen", "get_note_content", "{\"note_id\":1,\"offset\":0}"),
                1L,
                e -> {},
                metadata,
                null);
        assertThat(unseen).startsWith("Tool execution error").doesNotContain("private evidence");
        verify(notes, times(3)).requireActiveNoteAccess(1L);
        verify(notes, times(1)).getFreshNoteDetail(1L);
    }

    @Test
    void parallelSingleReadsRenderTheSameAtomicallyPinnedSnapshot() throws Exception {
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var fetched = new java.util.concurrent.atomic.AtomicInteger();
        when(notes.getFreshNoteDetail(1L)).thenAnswer(invocation -> {
            int version = fetched.incrementAndGet();
            barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
            return source(1, version, "version-" + version + " evidence");
        });
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> executor.executeTool(
                    AgentToolCall.request("one", "get_note_content", "{\"note_id\":1,\"offset\":0}"),
                    1L,
                    e -> {},
                    metadata,
                    null));
            var second = pool.submit(() -> executor.executeTool(
                    AgentToolCall.request("two", "get_note_content", "{\"note_id\":1,\"offset\":1}"),
                    1L,
                    e -> {},
                    metadata,
                    null));
            String one = first.get(10, java.util.concurrent.TimeUnit.SECONDS);
            String two = second.get(10, java.util.concurrent.TimeUnit.SECONDS);
            long pinnedVersion = metadata.readNote(1L).getVersion();
            assertThat(one).contains("version=" + pinnedVersion, "version-" + pinnedVersion);
            assertThat(two).contains("version=" + pinnedVersion, "ersion-" + pinnedVersion);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aggregateEvidenceCanBeRecoveredExactlyThroughExistingTaskResultPaging() throws Exception {
        properties.getContext().setMaxToolResultTokens(180);
        when(notes.getFreshNoteDetail(1L)).thenReturn(source(1, 3, "证据😀".repeat(200)));
        String original = execute("recorded", "{\"notes\":[{\"note_id\":1}]}");
        StringBuilder recovered = new StringBuilder();
        int offset = 0;
        for (int page = 0; page < 20; page++) {
            String result = executor.executeTool(
                    AgentToolCall.request(
                            "recover-" + page, "get_task_result", "{\"step\":1,\"offset\":" + offset + "}"),
                    1L,
                    e -> {},
                    metadata,
                    null);
            assertThat(budget.estimateTokens(result)).isLessThanOrEqualTo(180);
            recovered.append(result.substring(result.indexOf("\nNote content: ") + 15));
            String next = result.split("next_offset=")[1].split(" ")[0];
            if (next.equals("null")) break;
            int newOffset = Integer.parseInt(next);
            assertThat(newOffset).isGreaterThan(offset);
            offset = newOffset;
        }
        assertThat(recovered.toString()).isEqualTo(original);
        assertThat(json.readTree(recovered.toString())
                        .path("notes")
                        .get(0)
                        .path("version")
                        .asLong())
                .isEqualTo(3);
    }

    @Test
    void invalidRequestIsRejectedBeforeAnyRead() {
        for (String args : List.of(
                "{}",
                "{\"notes\":[]}",
                "{\"notes\":[{\"note_id\":1.5}]}",
                "{\"notes\":[{\"note_id\":1,\"offset\":0.5}]}",
                "{\"notes\":[{\"note_id\":1},{\"note_id\":1}]}",
                "{\"notes\":[{\"note_id\":-1}]}",
                "{\"notes\":[{\"note_id\":9223372036854775808}]}",
                "{\"notes\":[{\"note_id\":1,\"offset\":2147483648}]}")) {
            assertThat(execute("invalid", args)).startsWith("Tool execution error");
        }
        verifyNoInteractions(notes);
    }
}
