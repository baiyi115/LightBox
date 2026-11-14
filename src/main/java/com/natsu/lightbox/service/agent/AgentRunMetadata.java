package com.natsu.lightbox.service.agent;

import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AgentRunMetadata {
    private String stopReason;

    synchronized void stop(String reason) {
        stopReason = reason;
    }

    private final Map<Long, com.natsu.lightbox.vo.NoteDetailResponse> readNotes = new LinkedHashMap<>();

    synchronized void rememberNote(com.natsu.lightbox.vo.NoteDetailResponse note) {
        readNotes.put(note.getId(), note);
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
        var match = java.util.regex.Pattern.compile(
                        " offset=(\\d+) next_offset=(null|\\d+) has_more=(true|false) total_chars=(\\d+)")
                .matcher(result.split("\n", 2)[0]);
        if (!match.find()) return;
        int start = Integer.parseInt(match.group(1));
        int total = Integer.parseInt(match.group(4));
        int end = "null".equals(match.group(2)) ? total : Integer.parseInt(match.group(2));
        ReadProgress progress = noteProgress.computeIfAbsent(noteId, id -> new ReadProgress(total));
        progress.spans.add(new int[] {start, end});
        progress.steps.add(tools.size() + 1);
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
                .append(" evidence_steps=")
                .append(progress.steps)
                .append("\n"));
        return result.toString();
    }

    private static final class ReadProgress {
        final int total;
        final List<int[]> spans = new ArrayList<>();
        final List<Integer> steps = new ArrayList<>();

        ReadProgress(int total) {
            this.total = total;
        }

        int covered() {
            int end = 0;
            for (int[] span : spans.stream()
                    .sorted(java.util.Comparator.comparingInt(s -> s[0]))
                    .toList()) {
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
                + "Earlier exchanges may be omitted from context. Retrieve their exact evidence with get_task_result(step). "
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

    Map<String, Object> asMap() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tools", tools);
        data.put("references", references);
        data.put("actions", actions);
        data.put("checkpoint", checkpoint);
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
