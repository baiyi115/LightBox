package com.natsu.lightbox.service.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.natsu.lightbox.entity.AgentConversationEntity;
import com.natsu.lightbox.entity.AgentRunEntity;
import com.natsu.lightbox.entity.NoteEntity;
import com.natsu.lightbox.service.NoteService;
import com.natsu.lightbox.service.ai.AiClient;
import com.natsu.lightbox.service.ai.AiProperties;
import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.service.search.NoteSearchService;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Task-level evidence delivery with a deterministic client, never an LLM efficiency evaluation. */
class AgentOfflineBenchmarkTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String FIXTURE = "/agent-benchmark/suite-v1.json";
    private static final String FIXTURE_SHA256 = "3b0845853cfd3f021c5d9ac8a084bdd6e6f8154e33b9f98f0a95a2044ee7cc9f";
    private static final Pattern FIELD = Pattern.compile("(?m)^([a-z][a-z0-9_]+) = (.+)$");
    private static final Pattern PAGE = Pattern.compile(
            "Note \\[(\\d+)] version=(\\d+) offset=(\\d+) next_offset=(null|\\d+) has_more=(true|false) total_chars=(\\d+)(?: \\[E\\d+_\\d+])?\\r?\\nNote content: ([\\s\\S]*)");
    private static final Pattern SEARCH_BODY = Pattern.compile(
            "(?m)^Content \\[(\\d+)](?: version=\\d+ offset=\\d+)?:\\r?\\n(?:Evidence \\[E\\d+_\\d+]\\r?\\nNote content: )?");
    private static final Map<String, Pair> RESULTS = new LinkedHashMap<>();
    private static JsonNode suite;
    private static Map<Long, Source> sources;

    enum Mode {
        SINGLE_SAME_ROUND,
        BATCH
    }

    record Source(long id, long version, String title, Long parent, String content, String sha256) {}

    record Fragment(long noteId, Long version, int start, int end, int total, String content, String tool) {}

    record Pair(Observation single, Observation batch) {}

    record Observation(
            JsonNode delivery,
            JsonNode metadata,
            List<Fragment> fragments,
            List<Map<String, Object>> trace,
            List<Integer> callsPerRound,
            Set<Long> listed,
            int backendLoads,
            int accessChecks,
            long elapsedNanos) {}

    @BeforeAll
    static void runFrozenTasksAndWriteReport() throws Exception {
        byte[] bytes;
        try (InputStream input = AgentOfflineBenchmarkTest.class.getResourceAsStream(FIXTURE)) {
            assertThat(input).as("committed offline fixture").isNotNull();
            bytes = input.readAllBytes();
        }
        String normalizedFixture = new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertThat(sha256(normalizedFixture.getBytes(StandardCharsets.UTF_8)))
                .as("fixture changes require an explicit suite version review; ignore checkout CRLF")
                .isEqualTo(FIXTURE_SHA256);
        suite = JSON.readTree(bytes);
        sources = new LinkedHashMap<>();
        for (JsonNode note : suite.path("notes")) {
            Source source = new Source(
                    note.path("note_id").asLong(),
                    note.path("version").asLong(),
                    note.path("title").asText(),
                    note.path("parent_id").isNull()
                            ? null
                            : note.path("parent_id").asLong(),
                    note.path("content").asText(),
                    note.path("sha256").asText());
            assertThat(sha256(source.content().getBytes(StandardCharsets.UTF_8)))
                    .isEqualTo(source.sha256());
            assertThat(sources.put(source.id(), source)).isNull();
        }
        RESULTS.clear();
        List<Map<String, Object>> reports = new ArrayList<>();
        for (JsonNode task : suite.path("tasks")) {
            Observation single = execute(task, Mode.SINGLE_SAME_ROUND);
            Observation batch = execute(task, Mode.BATCH);
            RESULTS.put(task.path("id").asText(), new Pair(single, batch));
            reports.add(report(task, Mode.SINGLE_SAME_ROUND, single));
            reports.add(report(task, Mode.BATCH, batch));
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema_version", 1);
        report.put("suite_version", suite.path("suite_version").asText());
        report.put("fixture_sha256", FIXTURE_SHA256);
        report.put("execution", "offline_rule_driven_fake_client_real_agent_service_and_tools");
        report.put(
                "elapsed_scope", "local harness only; excludes network, real model, database and production latency");
        report.put(
                "comparison",
                "same frozen sources, required full ranges and evidence checks; no assumed round savings");
        report.put("runs", reports);
        Path output = Path.of("target", "agent-benchmark-report.json");
        Files.createDirectories(output.getParent());
        JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    }

    @Test
    void longSummaryMustReadHeadMiddleAndFinalDecisionWithTheSameEvidenceQuality() throws Exception {
        JsonNode task = task("long-summary");
        Pair pair = RESULTS.get("long-summary");
        assertEquivalent(task, pair);
        for (Observation run : List.of(pair.single(), pair.batch())) {
            assertThat(fullReads(run).size()).isGreaterThan(1);
            assertThat(run.delivery().at("/sources/0/fields/decision").asText()).isEqualTo("暂缓全量发布，先修复权限撤销后的读取路径");
            assertThat(run.delivery().at("/sources/0/fields/rejected_count").asText())
                    .isEqualTo("12");
            assertThat(run.delivery().at("/sources/0/fields/sample_count").asText())
                    .isEqualTo("480");
            assertThat(run.delivery().at("/sources/0/fields/exception").asText())
                    .isEqualTo("零异常仅指演示回放，不能解释为线上零异常");
            assertThat(run.delivery().at("/aggregate/rejection_fraction").asText())
                    .isEqualTo("12/480");
        }
    }

    @Test
    void treeSummaryMustExhaustCursorsDescendantsAndDuplicateTitlesWithoutIncludingAnotherRoot() throws Exception {
        JsonNode task = task("page-tree");
        Pair pair = RESULTS.get("page-tree");
        assertEquivalent(task, pair);
        for (Observation run : List.of(pair.single(), pair.batch())) {
            assertThat(run.listed()).containsExactlyInAnyOrder(201L, 202L, 203L, 204L, 205L);
            assertThat(run.delivery().at("/aggregate/open_items").asInt()).isEqualTo(6);
            assertThat(run.delivery().at("/aggregate/leaf_count").asInt()).isEqualTo(3);
            assertThat(run.trace())
                    .anyMatch(row ->
                            row.get("tool").equals("list_notes") && ((JsonNode) row.get("arguments")).has("cursor"));
            assertThat(run.fragments()).noneMatch(fragment -> fragment.noteId() == 299L);
        }
        // The original protocol already supports five independent reads in ONE model response.
        assertThat(pair.single().callsPerRound()).contains(5);
        assertThat(pair.single().callsPerRound().size())
                .isEqualTo(pair.batch().callsPerRound().size());
        assertThat(toolCount(pair.single(), "get_note_content")).isEqualTo(5);
        assertThat(toolCount(pair.batch(), "read_notes_batch")).isEqualTo(1);
    }

    @Test
    void searchComparisonMustReadBeyondExcerptsKeepAllSourcesAndReportDisagreement() throws Exception {
        JsonNode task = task("multi-source");
        Pair pair = RESULTS.get("multi-source");
        assertEquivalent(task, pair);
        for (Observation run : List.of(pair.single(), pair.batch())) {
            assertThat(toolCount(run, "search_notes")).isEqualTo(2);
            assertThat(run.delivery().path("comparisons")).hasSize(2);
            assertThat(run.delivery().at("/comparisons/0/relation").asText()).isEqualTo("different");
            assertThat(run.delivery().at("/sources/2/fields/applies_to").asText())
                    .isEqualTo("已批准未上线");
            assertThat(repeatedChars(run))
                    .as("search attachment and full read overlap is not a saving")
                    .isPositive();
            assertThat(run.fragments()).anyMatch(fragment -> fragment.version() == null);
            assertThat(run.callsPerRound().get(0)).isEqualTo(2);
            assertThat(fullReads(run)).allMatch(fragment -> fragment.version() != null);
        }
    }

    @Test
    void qualityGateMustRejectMissingRangesSourcesVersionsAndUnsupportedQuotes() throws Exception {
        for (JsonNode task : suite.path("tasks")) {
            Observation run = RESULTS.get(task.path("id").asText()).batch();
            assertThat(qualityErrors(task, run.delivery(), run.fragments())).isEmpty();
            ObjectNode missing = run.delivery().deepCopy();
            ((com.fasterxml.jackson.databind.node.ArrayNode) missing.path("sources")).remove(0);
            assertThat(qualityErrors(task, missing, run.fragments())).isNotEmpty();
            ObjectNode wrongVersion = run.delivery().deepCopy();
            ((ObjectNode) wrongVersion.path("sources").get(0)).put("version", 99999);
            assertThat(qualityErrors(task, wrongVersion, run.fragments())).isNotEmpty();
            ObjectNode forged = run.delivery().deepCopy();
            ((ObjectNode) forged.path("sources").get(0).path("citations").get(0)).put("quote", "invented evidence");
            assertThat(qualityErrors(task, forged, run.fragments())).isNotEmpty();
            long id = task.path("required_ranges").get(0).path("note_id").asLong();
            List<Fragment> missingTail = new ArrayList<>(run.fragments());
            for (int i = missingTail.size() - 1; i >= 0; i--) {
                if (missingTail.get(i).noteId() == id && missingTail.get(i).version() != null) {
                    missingTail.remove(i);
                    break;
                }
            }
            assertThat(qualityErrors(task, run.delivery(), missingTail)).isNotEmpty();
        }
        Observation searched = RESULTS.get("multi-source").single();
        assertThat(qualityErrors(
                        task("multi-source"),
                        searched.delivery(),
                        searched.fragments().stream()
                                .filter(f -> f.version() == null)
                                .toList()))
                .as("search attachments must not satisfy required versioned full-text ranges")
                .isNotEmpty();
    }

    private static void assertEquivalent(JsonNode task, Pair pair) throws Exception {
        for (Observation run : List.of(pair.single(), pair.batch())) {
            assertThat(qualityErrors(task, run.delivery(), run.fragments())).isEmpty();
            assertThat(run.callsPerRound().get(run.callsPerRound().size() - 1)).isZero();
            assertThat(run.metadata().path("read_coverage"))
                    .hasSize(task.path("required_ranges").size());
            for (JsonNode range : task.path("required_ranges")) {
                JsonNode coverage = elements(run.metadata().path("read_coverage")).stream()
                        .filter(row -> row.path("note_id").asLong()
                                == range.path("note_id").asLong())
                        .findFirst()
                        .orElseThrow();
                assertThat(coverage.path("version").asLong())
                        .isEqualTo(range.path("version").asLong());
                assertThat(coverage.path("complete").asBoolean()).isTrue();
                assertThat(coverage.path("covered_until").asInt())
                        .isEqualTo(range.path("end").asInt());
                assertThat(coverage.path("evidence_steps")).isNotEmpty();
            }
        }
        assertThat(pair.batch().delivery()).isEqualTo(pair.single().delivery());
    }

    private static Observation execute(JsonNode task, Mode mode) throws Exception {
        AiProperties properties = new AiProperties();
        properties
                .getContext()
                .setMaxToolResultTokens(suite.path("tool_result_token_budget").asInt());
        properties
                .getContext()
                .setMaxRequestTokens(suite.path("max_request_tokens").asInt());
        AgentContextBudget budget = new AgentContextBudget(properties);
        NoteService notes = mock(NoteService.class);
        AtomicInteger loads = new AtomicInteger();
        AtomicInteger accessChecks = new AtomicInteger();
        when(notes.getFreshNoteDetail(anyLong())).thenAnswer(invocation -> {
            loads.incrementAndGet();
            Source source = sources.get((Long) invocation.getArgument(0));
            if (source == null) throw new IllegalArgumentException("not in frozen corpus");
            return NoteDetailResponse.builder()
                    .id(source.id())
                    .version(source.version())
                    .title(source.title())
                    .parentId(source.parent())
                    .contentMd(source.content())
                    .build();
        });
        doAnswer(invocation -> {
                    accessChecks.incrementAndGet();
                    return null;
                })
                .when(notes)
                .requireActiveNoteAccess(anyLong());
        AgentNoteBrowser browser = mock(AgentNoteBrowser.class);
        when(browser.list(anyLong(), any(), any(), any(), any(), any(), anyInt()))
                .thenAnswer(invocation -> {
                    Long parent = invocation.getArgument(1);
                    String cursor = invocation.getArgument(5);
                    List<NoteEntity> children = sources.values().stream()
                            .filter(source -> java.util.Objects.equals(source.parent(), parent))
                            .sorted(Comparator.comparing(Source::title)
                                    .thenComparingLong(Source::id)
                                    .reversed())
                            .map(source -> {
                                NoteEntity note = new NoteEntity();
                                note.setId(source.id());
                                note.setTitle(source.title());
                                note.setParentId(source.parent());
                                note.setVersion(source.version());
                                return note;
                            })
                            .toList();
                    int start = 0;
                    if (cursor != null) {
                        long last = Long.parseLong(cursor.substring(cursor.lastIndexOf(':') + 1));
                        while (start < children.size() && children.get(start).getId() != last) start++;
                        assertThat(start).isLessThan(children.size());
                        start++;
                    }
                    int end = Math.min(children.size(), start + (Integer) invocation.getArgument(6));
                    return new AgentNoteBrowser.Page(
                            children.subList(start, end), end < children.size(), "parent:" + parent);
                });
        when(browser.cursor(any(), any()))
                .thenAnswer(invocation -> ((AgentNoteBrowser.Page) invocation.getArgument(0)).scope() + ":"
                        + ((NoteEntity) invocation.getArgument(1)).getId());
        NoteSearchService search = mock(NoteSearchService.class);
        when(search.searchReferences(anyString(), eq(1L), anyInt())).thenAnswer(invocation -> {
            JsonNode hits = task.path("search_hits").path((String) invocation.getArgument(0));
            assertThat(hits.isArray()).isTrue();
            return elements(hits).stream()
                    .map(id -> {
                        Source source = sources.get(id.asLong());
                        return new AiSearchReference(source.id(), source.title(), "候选摘要：不能证明参数、最终决定或生产状态。");
                    })
                    .toList();
        });
        AgentConversationService conversations = mock(AgentConversationService.class);
        AgentConversationEntity conversation = new AgentConversationEntity();
        conversation.setId(88L);
        conversation.setUserId(1L);
        when(conversations.resolveConversation(any(), any(), any(), any())).thenReturn(conversation);
        when(conversations.loadModelContext(any(), any())).thenReturn(List.of());
        when(conversations.beginTurn(any(), any(), any()))
                .thenReturn(new AgentConversationService.AgentTurn(88L, 101L, 102L));
        AgentRunService runs = mock(AgentRunService.class);
        AgentRunEntity run = new AgentRunEntity();
        run.setId(500L);
        when(runs.createAndAcquireRun(any(), any(), any(), any(), any())).thenReturn(run);
        List<AgentEvent> events = new ArrayList<>();
        doAnswer(invocation -> {
                    Consumer<AgentEvent> publisher = invocation.getArgument(2);
                    publisher.accept(invocation.getArgument(1));
                    return null;
                })
                .when(runs)
                .publishEvent(any(), any(), any());
        DeterministicClient client = new DeterministicClient(task, mode);
        AiClient ai = mock(AiClient.class);
        when(ai.chatStream(any(), any(), any())).thenAnswer(invocation -> client.respond(invocation.getArgument(0)));
        AgentPendingActionService pending = mock(AgentPendingActionService.class);
        AgentToolExecutor tools = new AgentToolExecutor(search, notes, pending, budget, JSON, browser);
        AgentService service = new AgentService(ai, conversations, pending, tools, budget, JSON, runs);
        long start = System.nanoTime();
        try {
            service.execute(1L, task.path("prompt").asText(), null, events::add);
        } finally {
            service.shutdownToolPool();
        }
        long elapsed = System.nanoTime() - start;
        assertThat(events).noneMatch(event -> event.type().equals("error"));
        var saved = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(conversations).completeAssistant(eq(102L), anyString(), saved.capture());
        verify(runs).transitionStatus(500L, AgentRunService.STATUS_SUCCEEDED, null);
        verifyNoInteractions(pending);
        verify(notes, never()).updateNote(any(), any());
        List<Map<String, Object>> trace = new ArrayList<>();
        List<Fragment> delivered = new ArrayList<>();
        for (AgentEvent event : events) {
            if (event.type().equals("tool_result")) {
                assertThat(event.data()).doesNotStartWith("Tool execution error");
                assertThat(budget.estimateTokens(event.data())).isLessThanOrEqualTo(budget.maxToolResultTokens());
                delivered.addAll(fragments(event.name(), event.data()));
            }
            if (event.type().equals("tool_call")) {
                trace.add(
                        Map.of("call_id", event.id(), "tool", event.name(), "arguments", JSON.readTree(event.data())));
            }
        }
        assertThat(client.delivery).isNotNull();
        assertThat(client.fragments)
                .as("every returned evidence fragment reached a model request before final delivery")
                .containsExactlyElementsOf(delivered);
        return new Observation(
                client.delivery,
                JSON.readTree(saved.getValue()),
                delivered,
                trace,
                List.copyOf(client.callsPerRound),
                Set.copyOf(client.listed),
                loads.get(),
                accessChecks.get(),
                elapsed);
    }

    /** It plans from observed tool outputs, never from expected_fields or required_ranges. */
    private static final class DeterministicClient {
        final JsonNode task;
        final Mode mode;
        final Set<String> processed = new HashSet<>();
        final Set<Long> listed = new LinkedHashSet<>();
        final Deque<Long> parents = new ArrayDeque<>();
        final Set<Long> queued = new HashSet<>();
        final Map<Long, Long> parentOf = new LinkedHashMap<>();
        final Map<Long, Integer> next = new LinkedHashMap<>();
        final List<Fragment> fragments = new ArrayList<>();
        final List<Integer> callsPerRound = new ArrayList<>();
        boolean searched;
        String cursor;
        int serial;
        JsonNode delivery;

        DeterministicClient(JsonNode task, Mode mode) {
            this.task = task;
            this.mode = mode;
            switch (task.path("kind").asText()) {
                case "summary" -> next.put(task.path("source_id").asLong(), 0);
                case "tree" -> {
                    parents.add(task.path("root_id").asLong());
                    queued.add(parents.peek());
                }
                case "search" -> {}
                default -> throw new IllegalArgumentException("unknown task");
            }
        }

        String respond(List<AgentMessage> messages) throws Exception {
            assertThat(callsPerRound.size())
                    .as("test-only runaway guard, not a production limit")
                    .isLessThan(150);
            for (AgentMessage message : messages) {
                if (!"tool".equals(message.getRole()) || !processed.add(message.getToolCallId())) continue;
                String name = message.getToolCallName();
                String result = message.getContent();
                assertThat(result).doesNotStartWith("Tool execution error");
                List<Fragment> received = fragments(name, result);
                fragments.addAll(received);
                if (name.equals("get_note_content") || name.equals("read_notes_batch")) {
                    for (Fragment fragment : received)
                        next.put(fragment.noteId(), fragment.end() == fragment.total() ? -1 : fragment.end());
                } else if (name.equals("search_notes")) {
                    var hit = Pattern.compile("(?m)^\\[(\\d+)] ").matcher(result);
                    while (hit.find()) next.putIfAbsent(Long.parseLong(hit.group(1)), 0);
                } else if (name.equals("list_notes")) {
                    JsonNode page = JSON.readTree(result);
                    for (JsonNode row : page.path("notes")) {
                        long id = row.path("note_id").asLong();
                        listed.add(id);
                        next.putIfAbsent(id, 0);
                        parentOf.put(id, row.path("parent_note_id").asLong());
                        if (queued.add(id)) parents.add(id);
                    }
                    cursor = page.path("next_cursor").isNull()
                            ? null
                            : page.path("next_cursor").asText();
                    if (!page.path("has_more").asBoolean()) {
                        parents.removeFirst();
                        cursor = null;
                    }
                }
            }
            List<Map<String, Object>> calls = new ArrayList<>();
            if (!parents.isEmpty()) {
                Map<String, Object> args = new LinkedHashMap<>();
                args.put("parent_note_id", parents.peek());
                args.put("limit", task.path("listing_limit").asInt());
                if (cursor != null) args.put("cursor", cursor);
                calls.add(call("list_notes", args));
            } else if (task.path("kind").asText().equals("search") && !searched) {
                for (JsonNode query : task.path("queries"))
                    calls.add(call("search_notes", Map.of("query", query.asText())));
                searched = true;
            } else {
                List<Map<String, Object>> requests = new ArrayList<>();
                next.forEach((id, offset) -> {
                    if (offset >= 0) requests.add(Map.of("note_id", id, "offset", offset));
                });
                if (mode == Mode.SINGLE_SAME_ROUND) {
                    for (Map<String, Object> request : requests) calls.add(call("get_note_content", request));
                } else {
                    for (int i = 0; i < requests.size(); i += 8)
                        calls.add(call(
                                "read_notes_batch",
                                Map.of("notes", requests.subList(i, Math.min(i + 8, requests.size())))));
                }
            }
            callsPerRound.add(calls.size());
            if (!calls.isEmpty()) return JSON.writeValueAsString(Map.of("tool_calls", calls));
            assertThat(next).isNotEmpty();
            assertThat(next.values()).containsOnly(-1);
            delivery = buildDelivery(task, fragments, parentOf);
            return JSON.writeValueAsString(delivery);
        }

        Map<String, Object> call(String name, Map<String, Object> arguments) throws Exception {
            return Map.of(
                    "id",
                    "offline-" + ++serial,
                    "function",
                    Map.of("name", name, "arguments", JSON.writeValueAsString(arguments)));
        }
    }

    private static List<Fragment> fragments(String tool, String result) throws Exception {
        List<Fragment> fragments = new ArrayList<>();
        if (tool.equals("get_note_content")) {
            var match = PAGE.matcher(result);
            assertThat(match.matches())
                    .as("complete untruncated single-page envelope")
                    .isTrue();
            int total = Integer.parseInt(match.group(6));
            int end = match.group(4).equals("null") ? total : Integer.parseInt(match.group(4));
            fragments.add(new Fragment(
                    Long.parseLong(match.group(1)),
                    Long.parseLong(match.group(2)),
                    Integer.parseInt(match.group(3)),
                    end,
                    total,
                    match.group(7),
                    tool));
        } else if (tool.equals("read_notes_batch")) {
            JsonNode batch = JSON.readTree(result);
            for (JsonNode row : batch.path("notes")) {
                assertThat(row.path("status").asText()).isEqualTo("read");
                int end = row.path("next_offset").isNull()
                        ? row.path("total_chars").asInt()
                        : row.path("next_offset").asInt();
                fragments.add(new Fragment(
                        row.path("note_id").asLong(),
                        row.path("version").asLong(),
                        row.path("offset").asInt(),
                        end,
                        row.path("total_chars").asInt(),
                        row.path("content").asText(),
                        tool));
            }
        } else if (tool.equals("search_notes")) {
            var match = SEARCH_BODY.matcher(result);
            List<Long> ids = new ArrayList<>();
            List<Integer> starts = new ArrayList<>();
            List<Integer> ends = new ArrayList<>();
            while (match.find()) {
                ids.add(Long.parseLong(match.group(1)));
                starts.add(match.end());
                ends.add(match.start());
            }
            for (int i = 0; i < ids.size(); i++) {
                String body = result.substring(starts.get(i), i + 1 < ids.size() ? ends.get(i + 1) : result.length())
                        .stripTrailing();
                body = body.replaceFirst("\\R\\.\\.\\.\\[truncated]$", "");
                fragments.add(new Fragment(
                        ids.get(i),
                        null,
                        0,
                        body.length(),
                        sources.get(ids.get(i)).content().length(),
                        body,
                        tool));
            }
        }
        for (Fragment fragment : fragments) {
            Source source = sources.get(fragment.noteId());
            assertThat(fragment.end() - fragment.start())
                    .isEqualTo(fragment.content().length());
            assertThat(fragment.content()).isEqualTo(source.content().substring(fragment.start(), fragment.end()));
            if (fragment.version() != null) assertThat(fragment.version()).isEqualTo(source.version());
        }
        return fragments;
    }

    /** Extract a structured evidence delivery from the actual versioned pages, not the answer key. */
    private static JsonNode buildDelivery(JsonNode task, List<Fragment> fragments, Map<Long, Long> parents) {
        Map<Long, List<Fragment>> grouped = new java.util.TreeMap<>();
        for (Fragment fragment : fragments)
            if (fragment.version() != null)
                grouped.computeIfAbsent(fragment.noteId(), id -> new ArrayList<>())
                        .add(fragment);
        ObjectNode delivery = JSON.createObjectNode();
        var rows = delivery.putArray("sources");
        Map<Long, Map<String, String>> values = new LinkedHashMap<>();
        grouped.forEach((id, pages) -> {
            pages.sort(Comparator.comparingInt(Fragment::start));
            String text = pages.stream().map(Fragment::content).collect(java.util.stream.Collectors.joining());
            Map<String, String> fields = new LinkedHashMap<>();
            ObjectNode row = rows.addObject();
            row.put("note_id", id);
            row.put("version", pages.get(0).version());
            var citations = row.putArray("citations");
            var match = FIELD.matcher(text);
            while (match.find()) {
                fields.put(match.group(1), match.group(2));
                ObjectNode citation = citations.addObject();
                citation.put("field", match.group(1));
                citation.put("start", match.start());
                citation.put("end", match.end());
                citation.put("quote", match.group());
            }
            row.set("fields", JSON.valueToTree(fields));
            values.put(id, fields);
        });
        ObjectNode aggregate = delivery.putObject("aggregate");
        if (task.path("kind").asText().equals("summary")) {
            Map<String, String> fields = values.values().iterator().next();
            aggregate.put("rejection_fraction", fields.get("rejected_count") + "/" + fields.get("sample_count"));
        } else if (task.path("kind").asText().equals("tree")) {
            aggregate.put("node_count", values.size());
            aggregate.put("leaf_count", (int) values.keySet().stream()
                    .filter(id -> !parents.containsValue(id))
                    .count());
            aggregate.put(
                    "open_items",
                    values.values().stream()
                            .mapToInt(fields -> Integer.parseInt(fields.get("open_items")))
                            .sum());
        }
        var comparisons = delivery.putArray("comparisons");
        if (task.path("kind").asText().equals("search")) {
            for (JsonNode key : suite.path("comparison_keys")) {
                Map<String, String> compared = new LinkedHashMap<>();
                values.forEach((id, fields) -> compared.put(id.toString(), fields.get(key.asText())));
                ObjectNode row = comparisons.addObject();
                row.put("key", key.asText());
                row.put("relation", new HashSet<>(compared.values()).size() == 1 ? "same" : "different");
                row.set("values", JSON.valueToTree(compared));
            }
        }
        return delivery;
    }

    /** Independent task rubric: exact source set, contiguous observed ranges, expected facts and quotes. */
    private static List<String> qualityErrors(JsonNode task, JsonNode answer, List<Fragment> fragments) {
        List<String> errors = new ArrayList<>();
        Set<Long> requiredIds = new LinkedHashSet<>();
        for (JsonNode range : task.path("required_ranges")) {
            long id = range.path("note_id").asLong();
            requiredIds.add(id);
            Source source = sources.get(id);
            BitSet observed = new BitSet();
            for (Fragment fragment : fragments) {
                if (fragment.noteId() == id
                        && java.util.Objects.equals(
                                fragment.version(), range.path("version").asLong()))
                    observed.set(fragment.start(), fragment.end());
            }
            int start = range.path("start").asInt();
            int end = range.path("end").asInt();
            if (end != source.content().length() || observed.nextClearBit(start) < end)
                errors.add("missing required range " + id);
            List<JsonNode> rows = elements(answer.path("sources")).stream()
                    .filter(row -> row.path("note_id").asLong() == id)
                    .toList();
            if (rows.size() != 1) {
                errors.add("missing/duplicate source " + id);
                continue;
            }
            JsonNode row = rows.get(0);
            if (row.path("version").asLong() != range.path("version").asLong()) errors.add("wrong version " + id);
            if (!row.path("fields").equals(task.path("expected_fields").path(Long.toString(id))))
                errors.add("wrong facts " + id);
            Set<String> cited = new LinkedHashSet<>();
            for (JsonNode citation : row.path("citations")) {
                int from = citation.path("start").asInt(-1);
                int to = citation.path("end").asInt(-1);
                String field = citation.path("field").asText();
                String quote = citation.path("quote").asText();
                if (from < 0
                        || to <= from
                        || to > source.content().length()
                        || !source.content().substring(from, to).equals(quote)
                        || observed.nextClearBit(Math.max(from, 0)) < to
                        || !quote.equals(
                                field + " = " + row.path("fields").path(field).asText()))
                    errors.add("unsupported citation " + id + ":" + field);
                cited.add(field);
            }
            Set<String> expectedFields = new LinkedHashSet<>();
            task.path("expected_fields").path(Long.toString(id)).fieldNames().forEachRemaining(expectedFields::add);
            if (!cited.equals(expectedFields)) errors.add("uncited fact " + id);
        }
        List<Long> actual = elements(answer.path("sources")).stream()
                .map(row -> row.path("note_id").asLong())
                .toList();
        if (actual.size() != requiredIds.size() || !new LinkedHashSet<>(actual).equals(requiredIds))
            errors.add("wrong source set");
        if (!answer.path("aggregate").equals(task.path("expected_aggregate"))) errors.add("wrong aggregate");
        if (!answer.path("comparisons").equals(task.path("expected_comparisons"))) errors.add("wrong comparison");
        return errors;
    }

    private static Map<String, Object> report(JsonNode task, Mode mode, Observation run) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("task", task.path("id").asText());
        report.put("mode", mode.name());
        report.put("required_ranges", task.path("required_ranges"));
        report.put(
                "source_manifest",
                elements(task.path("required_ranges")).stream()
                        .map(range -> {
                            Source source = sources.get(range.path("note_id").asLong());
                            return Map.of(
                                    "note_id", source.id(), "version", source.version(), "sha256", source.sha256());
                        })
                        .toList());
        report.put(
                "quality_passed",
                qualityErrors(task, run.delivery(), run.fragments()).isEmpty());
        report.put("quality_errors", qualityErrors(task, run.delivery(), run.fragments()));
        report.put("delivery", run.delivery());
        report.put("fake_model_rounds", run.callsPerRound().size());
        report.put("tool_calls_per_round", run.callsPerRound());
        report.put("tool_calls", run.trace().size());
        report.put("tool_trace", run.trace());
        report.put("listed_ids", run.listed().stream().sorted().toList());
        report.put("backend_full_snapshot_loads", run.backendLoads());
        report.put("access_only_checks", run.accessChecks());
        report.put("actual_returned_fragments", run.fragments());
        report.put(
                "actual_returned_utf16_chars",
                run.fragments().stream().mapToInt(f -> f.content().length()).sum());
        report.put("repeated_fragment_count", repeatedFragments(run));
        report.put("repeated_utf16_chars", repeatedChars(run));
        report.put(
                "overlap_scope",
                "same immutable fixture source, including search attachments whose version is unknown; not cache savings");
        report.put("read_coverage", run.metadata().path("read_coverage"));
        report.put("local_elapsed_nanos", run.elapsedNanos());
        Map<String, Object> usage = new LinkedHashMap<>();
        usage.put("status", "unknown");
        usage.put("reason", "fake client supplies no provider usage; character counts are not tokens");
        usage.put("input_tokens", null);
        usage.put("output_tokens", null);
        usage.put("cache_read_tokens", null);
        usage.put("cost", null);
        report.put("usage", usage);
        return report;
    }

    private static int repeatedChars(Observation run) {
        return overlap(run)[0];
    }

    private static int repeatedFragments(Observation run) {
        return overlap(run)[1];
    }

    private static int[] overlap(Observation run) {
        Map<Long, BitSet> seen = new LinkedHashMap<>();
        int chars = 0;
        int fragments = 0;
        for (Fragment fragment : run.fragments()) {
            BitSet previous = seen.computeIfAbsent(fragment.noteId(), id -> new BitSet());
            int overlap = previous.get(fragment.start(), fragment.end()).cardinality();
            chars += overlap;
            if (overlap > 0) fragments++;
            previous.set(fragment.start(), fragment.end());
        }
        return new int[] {chars, fragments};
    }

    private static List<Fragment> fullReads(Observation run) {
        return run.fragments().stream().filter(f -> f.version() != null).toList();
    }

    private static long toolCount(Observation run, String name) {
        return run.trace().stream().filter(row -> row.get("tool").equals(name)).count();
    }

    private static JsonNode task(String id) {
        return elements(suite.path("tasks")).stream()
                .filter(task -> task.path("id").asText().equals(id))
                .findFirst()
                .orElseThrow();
    }

    private static List<JsonNode> elements(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
