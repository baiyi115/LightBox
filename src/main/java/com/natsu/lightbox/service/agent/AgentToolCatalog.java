package com.natsu.lightbox.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** OpenAI-style tool schemas for the notes agent. Names must match {@link AgentToolExecutor}. */
public final class AgentToolCatalog {

    private AgentToolCatalog() {
    }

    public static List<Map<String, Object>> buildTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "search_notes",
                "description", "Search the user's notes by keyword. Returns matching notes with IDs and titles.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "query", Map.of("type", "string", "description", "Search keywords")
                    ),
                    "required", List.of("query")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "get_note_content",
                "description", "Get the full content of a note by its ID. Use this before editing a note.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "note_id", Map.of("type", "integer", "description", "The note ID")
                    ),
                    "required", List.of("note_id")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "list_folders",
                "description", "List the user's folders with IDs and full paths. Use this before creating a note in a named folder.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of()
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "create_note",
                "description", "Prepare a pending create-note action and show a confirmation card. This tool does not modify data until the user approves the card. Call it instead of asking for confirmation in prose.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "title", Map.of("type", "string", "description", "Note title"),
                        "content", Map.of("type", "string", "description", "Note content in Markdown format"),
                        "folder_id", Map.of("type", "integer", "description", "Optional parent folder ID")
                    ),
                    "required", List.of("title", "content")
                )
            )
        ));

        tools.add(Map.of(
            "type", "function",
            "function", Map.of(
                "name", "update_note",
                "description", "Prepare a pending note update and show a confirmation card. This tool does not modify data until the user approves the card. Always read the note first and call this tool instead of asking for confirmation in prose.",
                "parameters", Map.of(
                    "type", "object",
                    "properties", Map.of(
                        "note_id", Map.of("type", "integer", "description", "The note ID to update"),
                        "title", Map.of("type", "string", "description", "New note title"),
                        "content", Map.of("type", "string", "description", "New note content in Markdown format")
                    ),
                    "required", List.of("note_id")
                )
            )
        ));

        return tools;
    }
}
