package com.natsu.lightbox.service.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** OpenAI-style tool schemas for the notes agent. Names must match {@link AgentToolExecutor}. */
public final class AgentToolCatalog {

    private AgentToolCatalog() {}

    public static List<Map<String, Object>> buildTools() {
        List<Map<String, Object>> tools = new ArrayList<>();

        tools.add(Map.of(
                "type",
                "function",
                "function",
                Map.of(
                        "name", "search_notes",
                        "description",
                                "Search the user's notes by keyword for candidate IDs, titles and excerpts, plus partial text of the best few. Relevance-ranked results are not exhaustive. Use list_notes to enumerate a scope and get_note_content to read complete evidence.",
                        "parameters",
                                Map.of(
                                        "type", "object",
                                        "properties",
                                                Map.of(
                                                        "query",
                                                        Map.of("type", "string", "description", "Search keywords"),
                                                        "limit",
                                                        Map.of(
                                                                "type",
                                                                "integer",
                                                                "description",
                                                                "How many notes to return, 1-20. Default 5.")),
                                        "required", List.of("query")))));

        tools.add(Map.of(
                "type",
                "function",
                "function",
                Map.of(
                        "name", "get_note_content",
                        "description",
                                "Read a note snapshot in budget-sized pages. Follow next_offset until has_more=false before claiming full coverage. offset uses Java UTF-16 character positions. Use this before editing; subsequent pages use the same version during this task.",
                        "parameters",
                                Map.of(
                                        "type", "object",
                                        "properties",
                                                Map.of(
                                                        "note_id",
                                                        Map.of("type", "integer", "description", "The note ID"),
                                                        "offset",
                                                        Map.of(
                                                                "type",
                                                                "integer",
                                                                "description",
                                                                "Default 0; then use returned next_offset")),
                                        "required", List.of("note_id")))));

        tools.add(Map.of(
                "type",
                "function",
                "function",
                Map.of(
                        "name", "create_note",
                        "description",
                                "Prepare a pending create-note action and show a confirmation card. This tool does not modify data until the user approves the card. Call it instead of asking for confirmation in prose.",
                        "parameters",
                                Map.of(
                                        "type", "object",
                                        "properties",
                                                Map.of(
                                                        "title", Map.of("type", "string", "description", "Note title"),
                                                        "content",
                                                                Map.of(
                                                                        "type",
                                                                        "string",
                                                                        "description",
                                                                        "Note content in Markdown format"),
                                                        "parent_note_id",
                                                                Map.of(
                                                                        "type",
                                                                        "integer",
                                                                        "description",
                                                                        "Optional parent page ID; omit for a top-level page")),
                                        "required", List.of("title", "content")))));

        tools.add(Map.of(
                "type",
                "function",
                "function",
                Map.of(
                        "name", "update_note",
                        "description",
                                "Prepare a pending note update and show a confirmation card. This tool does not modify data until the user approves the card. Always read the note first and call this tool instead of asking for confirmation in prose.",
                        "parameters",
                                Map.of(
                                        "type", "object",
                                        "properties",
                                                Map.of(
                                                        "note_id",
                                                                Map.of(
                                                                        "type",
                                                                        "integer",
                                                                        "description",
                                                                        "The note ID to update"),
                                                        "title",
                                                                Map.of(
                                                                        "type",
                                                                        "string",
                                                                        "description",
                                                                        "New note title"),
                                                        "content",
                                                                Map.of(
                                                                        "type",
                                                                        "string",
                                                                        "description",
                                                                        "New note content in Markdown format")),
                                        "required", List.of("note_id")))));

        tools.add(tool(
                "read_notes_batch",
                "Read 1-8 explicit note IDs together under ONE shared result budget. Prefer this for comparing known sources; use list_notes/search_notes to discover IDs first. Each item has a pinned version, UTF-16 offset, next_offset, has_more and status. Follow each next_offset for missing text. deferred means no content fit; retry fewer sources or get_note_content. unavailable and invalid_offset are NOT read evidence. A final page alone does not establish full coverage; consult the range ledger. Does not enumerate or expand scope, and does not edit notes.",
                Map.of(
                        "notes",
                        Map.of(
                                "type",
                                "array",
                                "minItems",
                                1,
                                "maxItems",
                                AgentNoteBatch.MAX_NOTES,
                                "items",
                                Map.of(
                                        "type",
                                        "object",
                                        "properties",
                                        Map.of(
                                                "note_id", Map.of("type", "integer", "minimum", 1),
                                                "offset",
                                                        Map.of(
                                                                "type",
                                                                "integer",
                                                                "minimum",
                                                                0,
                                                                "description",
                                                                "Default 0; then the source's returned next_offset")),
                                        "required",
                                        List.of("note_id")))),
                List.of("notes")));
        tools.add(tool(
                "list_notes",
                "List owned pages with stable title-descending pagination. Omit parent_note_id to scan all pages; use 0 for root pages or a page ID for its direct children. For exhaustive summaries, enumerate the selected scope and follow next_cursor until has_more=false. Date filters use ONLY a leading YYYY-MM-DD in the TITLE, never import/update time. Without date filters, title ordering is not a guarantee of event chronology. Title matches are literal substrings.",
                Map.of(
                        "parent_note_id", Map.of("type", "integer"),
                        "title_contains", Map.of("type", "string"),
                        "date_from",
                                Map.of("type", "string", "description", "Inclusive date from title prefix, YYYY-MM-DD"),
                        "date_to",
                                Map.of("type", "string", "description", "Inclusive date from title prefix, YYYY-MM-DD"),
                        "cursor",
                                Map.of(
                                        "type",
                                        "string",
                                        "description",
                                        "Use returned next_cursor unchanged; keep filters unchanged"),
                        "limit", Map.of("type", "integer", "description", "Page size 1-50; default 20")),
                List.of()));
        tools.add(tool(
                "save_task_progress",
                "Save a checkpoint for this task before lengthy exploration: scope, confirmed findings WITH source note IDs and offsets, unread notes/pages, next cursor, and unresolved questions. Persists across context trimming during this run. Record evidence faithfully; repeated items across clients do not establish one unresolved incident. Does not create or edit user notes.",
                Map.of(
                        "progress",
                        Map.of(
                                "type",
                                "string",
                                "description",
                                "Concise checkpoint, at most 1000 estimated tokens; do not copy whole documents")),
                List.of("progress")));
        tools.add(tool(
                "get_task_result",
                "Retrieve exact evidence from an earlier tool step in this task. Step numbers are in task working memory; step=0 returns the complete step directory. Follow next_offset for more content.",
                Map.of(
                        "step", Map.of("type", "integer"),
                        "offset", Map.of("type", "integer", "description", "UTF-16 character offset; default 0")),
                List.of("step")));
        return tools;
    }

    private static Map<String, Object> tool(
            String name, String description, Map<String, Object> properties, List<String> required) {
        return Map.of(
                "type",
                "function",
                "function",
                Map.of(
                        "name",
                        name,
                        "description",
                        description,
                        "parameters",
                        Map.of("type", "object", "properties", properties, "required", required)));
    }
}
