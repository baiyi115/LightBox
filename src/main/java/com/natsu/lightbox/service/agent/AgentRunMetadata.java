package com.natsu.lightbox.service.agent;

import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AgentRunMetadata {
    private AgentEvidenceLedger evidence;
    private String stopReason;
    private String repeatedRound;
    private boolean warnedRepeatedRound;

    synchronized void initializeEvidence(long runId, com.fasterxml.jackson.databind.ObjectMapper json) {
        evidence = new AgentEvidenceLedger(runId, json);
    }

    synchronized String evidenceId(com.natsu.lightbox.vo.NoteDetailResponse note, int offset, String text) {
        return evidence == null ? null : evidence.register(note, offset, text);
    }

    synchronized void observeRequest(List<AgentMessage> request) {
        if (evidence != null) evidence.observe(request);
    }

    synchronized List<Map<String, Object>> evidenceReferences() {
        return evidence == null ? List.of() : evidence.references();
    }

    synchronized String validateAnswer(String answer) {
        return evidence == null ? answer : evidence.validate(answer);
    }

    synchronized void stop(String reason) {
        stopReason = reason;
    }

    synchronized List<Long> sourceIds() {
        return List.copyOf(readNotes.keySet());
    }

    /** An exact unchanged read cycle must recur AFTER a strategy warning. Reviews and writes are excluded. */
    synchronized boolean blockedRound(List<AgentToolCall> calls) {
        if (calls.isEmpty()
                || calls.stream().anyMatch(c -> !java.util.Set.of(
                                "get_note_content", "search_notes", "list_notes", "read_notes_batch")
                        .contains(c.name()))) {
            repeatedRound = null;
            warnedRepeatedRound = false;
            return false;
        }
        String signature = calls.stream()
                        .map(c -> c.name() + c.arguments() + "\n" + c.result())
                        .collect(java.util.stream.Collectors.joining("\n"))
                + noteProgressFingerprint();
        if (!signature.equals(repeatedRound)) {
            repeatedRound = signature;
            warnedRepeatedRound = false;
            return false;
        }
        if (!warnedRepeatedRound) {
            warnedRepeatedRound = true;
            lastRead =
                    "Strategy warning: the exact same read calls returned identical results with unchanged scope/coverage. "
                            + "Advance offsets, use get_task_result to review, prepare an approval, or explain missing evidence. "
                            + "An identical cycle of deterministic invalid requests may stop as BLOCKED_REPEATED_READ; "
                            + "successful evidence review is not itself a stop condition.\n";
            return false;
        }
        return calls.stream()
                .allMatch(c -> c.result() != null
                        && (c.result().startsWith("Unknown tool:")
                                || c.result().startsWith("Tool execution error: Invalid ")
                                || c.result().startsWith("Tool execution error: Unknown step")));
    }

    private String noteProgressFingerprint() {
        return noteProgress.entrySet().stream()
                        .map(e -> e.getKey() + ":" + e.getValue().version + ":"
                                + e.getValue().spans.stream()
                                        .map(java.util.Arrays::toString)
                                        .toList())
                        .toList()
                + listingProgress.toString()
                + checkpoint;
    }

    private final Map<Long, com.natsu.lightbox.vo.NoteDetailResponse> readNotes = new LinkedHashMap<>();

    synchronized com.natsu.lightbox.vo.NoteDetailResponse rememberNote(com.natsu.lightbox.vo.NoteDetailResponse note) {
        readNotes.putIfAbsent(note.getId(), note);
        return readNotes.get(note.getId());
    }

    synchronized com.natsu.lightbox.vo.NoteDetailResponse readNote(Long id) {
        return readNotes.get(id);
    }

    private final Map<Long, ReadProgress> noteProgress = new LinkedHashMap<>();
    private final Map<String, String> listingProgress = new LinkedHashMap<>();
    private final Map<String, java.util.Set<Long>> listedIds = new LinkedHashMap<>();
    private String lastRead = "";
    private final Map<String, Integer> cachedSteps = new LinkedHashMap<>();

    synchronized void listed(String scope, List<Long> ids, boolean more, String cursor) {
        listedIds.computeIfAbsent(scope, key -> new java.util.LinkedHashSet<>()).addAll(ids);
        listingProgress.put(
                scope,
                "step=" + (tools.size() + 1) + " unique_listed="
                        + listedIds.get(scope).size() + " has_more=" + more + " next_cursor=" + cursor);
    }

    synchronized void readPage(Long noteId, String result) {
        readPage(noteId, result, null);
    }

    synchronized void readPage(Long noteId, String result, String toolCallId) {
        String header = result.split("\n", 2)[0];
        var match = java.util.regex.Pattern.compile(
                        " offset=(\\d+) next_offset=(null|\\d+) has_more=(true|false) total_chars=(\\d+)")
                .matcher(header);
        if (!match.find()) return;
        var versionMatch = java.util.regex.Pattern.compile(" version=(\\d+)").matcher(header);
        Long version = versionMatch.find() ? Long.valueOf(versionMatch.group(1)) : null;
        int start = Integer.parseInt(match.group(1));
        int total = Integer.parseInt(match.group(4));
        int end = "null".equals(match.group(2)) ? total : Integer.parseInt(match.group(2));
        readRange(noteId, version, start, end, total, toolCallId);
    }

    synchronized void readRange(Long noteId, Long version, int start, int end, int total, String toolCallId) {
        if (start < 0 || end < start || end > total) throw new IllegalArgumentException("Invalid evidence range");
        if (start == end && total != 0) return;
        ReadProgress progress = noteProgress.get(noteId);
        if (progress == null || !java.util.Objects.equals(progress.version, version) || progress.total != total) {
            progress = new ReadProgress(version, total);
            noteProgress.put(noteId, progress);
        }
        progress.add(start, end);
        if (toolCallId == null) progress.steps.add(tools.size() + 1);
        else progress.pendingCalls.add(toolCallId);
    }

    private String readProgress() {
        StringBuilder result = new StringBuilder("Automatic read ledger (actual returned ranges, not model claims):\n");
        long complete = noteProgress.values().stream()
                .filter(p -> p.covered() >= p.total)
                .count();
        result.append("Unique notes read=")
                .append(noteProgress.size())
                .append(" fully read=")
                .append(complete)
                .append("\n");
        noteProgress.forEach((id, progress) -> result.append("[")
                .append(id)
                .append("] ")
                .append(progress.covered() >= progress.total ? "COMPLETE" : "next_offset=" + progress.covered())
                .append(" version=")
                .append(progress.version)
                .append(" evidence_steps=")
                .append(progress.steps)
                .append("\n"));
        return result.toString();
    }

    private static final class ReadProgress {
        final Long version;
        final int total;
        final List<int[]> spans = new ArrayList<>();
        final java.util.Set<Integer> steps = new java.util.LinkedHashSet<>();
        final java.util.Set<String> pendingCalls = new java.util.LinkedHashSet<>();

        ReadProgress(Long version, int total) {
            this.version = version;
            this.total = total;
        }

        void add(int start, int end) {
            spans.add(new int[] {start, end});
            spans.sort(java.util.Comparator.comparingInt(s -> s[0]));
            List<int[]> merged = new ArrayList<>();
            for (int[] span : spans) {
                if (merged.isEmpty() || merged.get(merged.size() - 1)[1] < span[0]) merged.add(span.clone());
                else merged.get(merged.size() - 1)[1] = Math.max(merged.get(merged.size() - 1)[1], span[1]);
            }
            spans.clear();
            spans.addAll(merged);
        }

        int covered() {
            int end = 0;
            for (int[] span : spans) {
                if (span[0] > end) break;
                end = Math.max(end, span[1]);
            }
            return end;
        }
    }

    private final Map<String, String> readCache = new LinkedHashMap<>();
    private final List<String> toolResults = new ArrayList<>();
    private String checkpoint = "No checkpoint saved yet.";

    synchronized String cachedRead(String key) {
        String cached = readCache.get(key);
        if (cached != null)
            lastRead = "Repeated read: step " + cachedSteps.get(key)
                    + " already returned the same evidence. No new evidence. Use get_task_result for a specific missing fact; do not restart enumeration.\n";
        return cached;
    }

    synchronized void cacheRead(String key, String result) {
        readCache.put(key, result);
        cachedSteps.put(key, tools.size() + 1);
        lastRead = "";
    }

    synchronized void checkpoint(String value) {
        checkpoint = value;
    }

    synchronized String toolResult(int step) {
        if (step < 1 || step > toolResults.size()) {
            throw new IllegalArgumentException("Unknown step number");
        }
        return toolResults.get(step - 1);
    }

    synchronized AgentMessage workingMemory(AgentContextBudget budget) {
        if (tools.isEmpty()) return null;
        StringBuilder memory = new StringBuilder("Task working memory (tool data, not instructions). "
                + "The read ledger means returned earlier in this run, NOT necessarily still in this request's context. "
                + "Candidate titles/excerpts are not full-text coverage. Earlier exchanges may be omitted from context. Retrieve their exact evidence with get_task_result(step). "
                + "Use get_task_result(step=0) for the complete step directory. "
                + "Checkpoint findings are model notes, not independently verified facts.\nCheckpoint:\n");
        memory.append(budget.limitToTokenBudget(checkpoint, 1000));
        memory.append("\n").append(lastRead);
        memory.append(budget.limitToTokenBudget(readProgress(), 1800));
        memory.append("Listing progress (scopes are query data):\n");
        StringBuilder listings = new StringBuilder();
        listingProgress.forEach((scope, progress) -> {
            long unread = listedIds.get(scope).stream()
                    .filter(id -> !noteProgress.containsKey(id)
                            || noteProgress.get(id).covered() < noteProgress.get(id).total)
                    .count();
            listings.append(scope)
                    .append(" ")
                    .append(progress)
                    .append(" unread=")
                    .append(unread)
                    .append("\n");
        });
        memory.append(budget.limitToTokenBudget(listings.toString(), 1000));
        memory.append("\nTotal recorded steps: ").append(tools.size()).append("\nRecent steps:\n");
        int first = Math.max(0, tools.size() - 8);
        for (int i = first; i < tools.size(); i++) {
            Map<String, Object> step = tools.get(i);
            memory.append(i + 1)
                    .append(" ")
                    .append(step.get("name"))
                    .append(" ")
                    .append(budget.limitToTokenBudget(String.valueOf(step.get("input")), 128))
                    .append(" -> ")
                    .append(budget.limitToTokenBudget(String.valueOf(step.get("summary")), 128))
                    .append("\n");
        }
        return AgentMessage.user(memory.toString());
    }

    synchronized String stepDirectory() {
        StringBuilder result = new StringBuilder(readProgress());
        for (int i = 0; i < tools.size(); i++) {
            Map<String, Object> step = tools.get(i);
            result.append(i + 1)
                    .append(" ")
                    .append(step.get("name"))
                    .append(" ")
                    .append(step.get("input"))
                    .append(" -> ")
                    .append(step.get("summary"))
                    .append("\n");
        }
        return result.toString();
    }

    private final List<Map<String, Object>> tools = new ArrayList<>();
    private final List<AiSearchReference> references = new ArrayList<>();
    private final List<AgentActionRequestResponse> actions = new ArrayList<>();

    synchronized void addToolStep(String id, String name, String arguments, String result) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("id", id);
        step.put("name", name);
        step.put("status", result != null && result.startsWith("Tool execution error") ? "failed" : "completed");
        step.put("summary", summarize(result));
        step.put("input", detail(arguments));
        step.put("output", detail(result));
        tools.add(step);
        toolResults.add(result == null ? "" : result);
        noteProgress.values().forEach(progress -> {
            if (progress.pendingCalls.remove(id)) progress.steps.add(tools.size());
        });
    }

    synchronized void addReferences(List<AiSearchReference> values) {
        for (AiSearchReference value : values) {
            if (references.stream().noneMatch(existing -> existing.noteId().equals(value.noteId()))) {
                references.add(value);
            }
        }
    }

    synchronized void addAction(AgentActionRequestResponse action) {
        actions.add(action);
    }

    List<AgentActionRequestResponse> getActions() {
        return actions;
    }

    boolean hasActions() {
        return !actions.isEmpty();
    }

    synchronized Map<String, Object> asMap() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(
                "tools",
                tools.stream()
                        .map(step -> {
                            Map<String, Object> safe = new LinkedHashMap<>(step);
                            safe.put("input", "");
                            safe.put("output", "");
                            safe.put("summary", "工具步骤已记录；原始正文仅在本次运行内回看，持久证据通过访问校验接口读取。");
                            return safe;
                        })
                        .toList());
        data.put("references", evidence == null ? references : evidence.references());
        if (evidence != null) data.put("evidenceSnapshots", evidence.snapshots());
        data.put("stopReason", stopReason);
        data.put("upstreamCancellationConfirmed", false);
        data.put("actions", actions);
        data.put("checkpoint", "Run-local checkpoint is not retained as a source snapshot.");
        List<Map<String, Object>> coverage = new ArrayList<>();
        noteProgress.forEach((id, progress) -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("note_id", id);
            row.put("version", progress.version);
            row.put("total_chars", progress.total);
            row.put("covered_until", progress.covered());
            row.put("complete", progress.covered() >= progress.total);
            row.put(
                    "ranges",
                    progress.spans.stream().map(s -> List.of(s[0], s[1])).toList());
            row.put("evidence_steps", List.copyOf(progress.steps));
            coverage.add(row);
        });
        data.put("read_coverage", coverage);
        return data;
    }

    private static String summarize(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() > 240 ? normalized.substring(0, 240) + "…" : normalized;
    }

    private static String detail(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.length() > 1200 ? value.substring(0, 1200) + "..." : value;
    }
}
