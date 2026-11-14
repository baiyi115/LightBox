package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Explicit-source evidence packing. The serialized envelope, not each note, owns the budget. */
final class AgentNoteBatch {
    static final int MAX_NOTES = 8;

    private AgentNoteBatch() {}

    static List<Request> parse(JsonNode args) {
        JsonNode notes = args.path("notes");
        if (!notes.isArray() || notes.isEmpty() || notes.size() > MAX_NOTES) {
            throw new IllegalArgumentException(
                    "notes must contain 1-8 explicit note IDs; split larger scopes into batches");
        }
        List<Request> requests = new ArrayList<>();
        var ids = new HashSet<Long>();
        for (JsonNode item : notes) {
            JsonNode id = item.path("note_id");
            JsonNode offset = item.path("offset");
            if (!id.isIntegralNumber()
                    || !id.canConvertToLong()
                    || id.longValue() <= 0
                    || (!offset.isMissingNode()
                            && (!offset.isIntegralNumber() || !offset.canConvertToInt() || offset.intValue() < 0))) {
                throw new IllegalArgumentException(
                        "Each item requires a positive integer note_id and an optional nonnegative integer offset");
            }
            if (!ids.add(id.longValue()))
                throw new IllegalArgumentException("Duplicate note_id; request each source once per batch");
            requests.add(new Request(id.longValue(), offset.isMissingNode() ? 0 : offset.intValue()));
        }
        return requests;
    }

    static Result read(
            List<Request> requests,
            Function<Long, NoteDetailResponse> loader,
            AgentContextBudget budget,
            ObjectMapper json)
            throws Exception {
        return read(requests, loader, budget, json, null);
    }

    static Result read(
            List<Request> requests,
            Function<Long, NoteDetailResponse> loader,
            AgentContextBudget budget,
            ObjectMapper json,
            AgentRunMetadata metadata)
            throws Exception {
        List<Item> items = new ArrayList<>();
        for (Request request : requests) {
            if (Thread.currentThread().isInterrupted())
                throw new java.util.concurrent.CancellationException("Interrupted");
            try {
                NoteDetailResponse note = loader.apply(request.noteId());
                String source = note.getContentMd() == null ? "" : note.getContentMd();
                AgentTextPage.validateOffset(source, request.offset());
                items.add(new Item(request, note, source, null));
            } catch (java.util.concurrent.CancellationException ex) {
                throw ex;
            } catch (AgentTextPage.InvalidOffsetException ex) {
                items.add(new Item(request, null, "", "invalid_offset"));
            } catch (Exception ex) {
                // Do not reveal whether an inaccessible ID exists or expose service exception text.
                items.add(new Item(request, null, "", "unavailable"));
            }
        }
        String result = serialize(items, json);
        int maximum = budget.maxToolResultTokens();
        if (budget.estimateTokens(result) > maximum) {
            throw new IllegalArgumentException("Tool budget too small for batch metadata; request fewer notes");
        }
        // Reserve every item's metadata first, then fairly share remaining space. Unused space flows
        // forward, and a second pass redistributes leftovers to earlier long sources.
        for (int i = 0; i < items.size(); i++) {
            int remaining = maximum - budget.estimateTokens(result);
            int eligible = 0;
            for (int j = i; j < items.size(); j++) if (items.get(j).canAdvance()) eligible++;
            if (items.get(i).canAdvance()) {
                result = fill(items, items.get(i), budget.estimateTokens(result) + remaining / eligible, budget, json);
            }
        }
        for (Item item : items) if (item.canAdvance()) result = fill(items, item, maximum, budget, json);
        if (metadata != null) {
            // Reserve citation metadata BEFORE final packing, never truncate a JSON envelope afterwards.
            for (Item item : items)
                if (item.error == null)
                    item.end = safeEnd(
                            item.source, Math.min(item.end, item.request.offset() + AgentEvidenceLedger.MAX_EXCERPT));
            for (Item item : items)
                if (item.error == null && item.end > item.request.offset())
                    item.citationId = metadata.evidenceId(
                            item.note, item.request.offset(), item.source.substring(item.request.offset(), item.end));
            result = serialize(items, json);
            while (budget.estimateTokens(result) > maximum) {
                Item longest = items.stream()
                        .filter(i -> i.end > i.request.offset())
                        .max(java.util.Comparator.comparingInt(i -> i.end - i.request.offset()))
                        .orElseThrow();
                longest.end = safeEnd(longest.source, Math.max(longest.request.offset(), longest.end - 16));
                longest.citationId = metadata.evidenceId(
                        longest.note,
                        longest.request.offset(),
                        longest.source.substring(longest.request.offset(), longest.end));
                result = serialize(items, json);
            }
        }
        return new Result(result, items);
    }

    private static String fill(List<Item> items, Item item, int ceiling, AgentContextBudget budget, ObjectMapper json)
            throws Exception {
        int start = item.end;
        int low = start;
        // No plaintext can fit more than about four UTF-16 units per estimated token.
        int high = (int) Math.min(item.source.length(), (long) start + 4L * budget.maxToolResultTokens());
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            item.end = safeEnd(item.source, middle);
            if (budget.estimateTokens(serialize(items, json)) <= ceiling) low = middle;
            else high = middle - 1;
        }
        item.end = Math.max(start, safeEnd(item.source, low));
        return serialize(items, json);
    }

    private static int safeEnd(String source, int end) {
        return end > 0
                        && end < source.length()
                        && Character.isHighSurrogate(source.charAt(end - 1))
                        && Character.isLowSurrogate(source.charAt(end))
                ? end - 1
                : end;
    }

    private static String serialize(List<Item> items, ObjectMapper json) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Item item : items) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("note_id", item.request.noteId());
            if (item.error != null) {
                row.put("status", item.error);
                rows.add(row);
                continue;
            }
            row.put("status", item.end == item.request.offset() && item.canAdvance() ? "deferred" : "read");
            String title = item.note.getTitle() == null ? "" : item.note.getTitle();
            int titleEnd = title.offsetByCodePoints(0, Math.min(64, title.codePointCount(0, title.length())));
            row.put("title", title.substring(0, titleEnd));
            row.put("version", item.note.getVersion());
            row.put("offset", item.request.offset());
            row.put("next_offset", item.canAdvance() ? item.end : null);
            row.put("has_more", item.canAdvance());
            row.put("total_chars", item.source.length());
            row.put("content", item.source.substring(item.request.offset(), item.end));
            if (item.citationId != null) row.put("citation_id", item.citationId);
            rows.add(row);
        }
        return json.writeValueAsString(Map.of("schema_version", 1, "notes", rows));
    }

    record Request(long noteId, int offset) {}

    record Result(String json, List<Item> items) {
        void recordCoverage(AgentRunMetadata metadata, String toolCallId) {
            for (Item item : items) {
                if (item.error == null && (item.end > item.request.offset() || item.source.isEmpty())) {
                    metadata.rememberNote(item.note);
                    metadata.readRange(
                            item.request.noteId(),
                            item.note.getVersion(),
                            item.request.offset(),
                            item.end,
                            item.source.length(),
                            toolCallId);
                }
            }
        }

        List<com.natsu.lightbox.service.ai.AiSearchReference> references() {
            return items.stream()
                    .filter(i -> i.error == null && (i.end > i.request.offset() || i.source.isEmpty()))
                    .map(i -> new com.natsu.lightbox.service.ai.AiSearchReference(
                            i.request.noteId(), i.note.getTitle(), "Read note content"))
                    .toList();
        }
    }

    private static final class Item {
        final Request request;
        final NoteDetailResponse note;
        final String source;
        final String error;
        int end;
        String citationId;

        Item(Request request, NoteDetailResponse note, String source, String error) {
            this.request = request;
            this.note = note;
            this.source = source;
            this.error = error;
            this.end = request.offset();
        }

        boolean canAdvance() {
            return error == null && end < source.length();
        }
    }
}
