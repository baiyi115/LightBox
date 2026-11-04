package com.natsu.lightbox.service.agent;

import com.natsu.lightbox.service.ai.AiSearchReference;
import com.natsu.lightbox.vo.AgentActionRequestResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AgentRunMetadata {
    private final Map<Long, com.natsu.lightbox.vo.NoteDetailResponse> readNotes = new LinkedHashMap<>();

    void rememberNote(com.natsu.lightbox.vo.NoteDetailResponse note) {
        readNotes.put(note.getId(), note);
    }

    com.natsu.lightbox.vo.NoteDetailResponse readNote(Long id) {
        return readNotes.get(id);
    }

    private final List<Map<String, Object>> tools = new ArrayList<>();
    private final List<AiSearchReference> references = new ArrayList<>();
    private final List<AgentActionRequestResponse> actions = new ArrayList<>();

    void addToolStep(String id, String name, String arguments, String result) {
        Map<String, Object> step = new LinkedHashMap<>();
        step.put("id", id);
        step.put("name", name);
        step.put("status", result != null && result.startsWith("Tool execution error") ? "failed" : "completed");
        step.put("summary", summarize(result));
        step.put("input", detail(arguments));
        step.put("output", detail(result));
        tools.add(step);
    }

    void addReferences(List<AiSearchReference> values) {
        for (AiSearchReference value : values) {
            if (references.stream().noneMatch(existing -> existing.noteId().equals(value.noteId()))) {
                references.add(value);
            }
        }
    }

    void addAction(AgentActionRequestResponse action) {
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
