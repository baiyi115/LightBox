package com.natsu.lightbox.service.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.vo.NoteDetailResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.regex.Pattern;

/** Run-local provenance. Only text retained in the fitted request becomes durable evidence. */
final class AgentEvidenceLedger {
    static final int MAX_EXCERPT = 2000;
    static final int MAX_SNAPSHOT_CHARS = 64000;
    private final long runId;
    private final ObjectMapper json;
    private final Map<String, Candidate> candidates = new LinkedHashMap<>();
    private final Map<String, Map<String, Object>> delivered = new LinkedHashMap<>();
    private final String expiresAt = Instant.now().plus(7, ChronoUnit.DAYS).toString();
    private int retained;

    AgentEvidenceLedger(long runId, ObjectMapper json) {
        this.runId = runId;
        this.json = json;
    }

    synchronized String register(NoteDetailResponse note, int offset, String excerpt) {
        if (note == null || note.getId() == null || excerpt == null || excerpt.isEmpty()) return null;
        String source = Objects.toString(note.getContentMd(), "");
        if (offset < 0
                || offset + excerpt.length() > source.length()
                || !source.regionMatches(offset, excerpt, 0, excerpt.length())) return null;
        String key = note.getId() + ":" + note.getVersion() + ":" + offset + ":" + sha256(excerpt);
        for (Candidate c : candidates.values()) if (c.key.equals(key)) return c.id;
        String id = "E" + runId + "_" + (candidates.size() + 1);
        candidates.put(id, new Candidate(id, key, note, offset, excerpt));
        return id;
    }

    /** Called only on the final request, after all compaction. User/model prose never grants provenance. */
    synchronized void observe(List<AgentMessage> messages) {
        for (AgentMessage message : messages) {
            if (!"tool".equals(message.getRole()) && !"current_note_evidence".equals(message.getToolCallName()))
                continue;
            String body = Objects.toString(message.getContent(), "");
            for (Candidate candidate : candidates.values()) {
                String marker = "[" + candidate.id + "]";
                int at = body.indexOf(marker);
                if (at < 0) continue;
                int contentAt = body.indexOf("\nNote content: ", at + marker.length());
                if (contentAt < 0) continue;
                int start = contentAt + "\nNote content: ".length();
                int matched = 0;
                while (matched < candidate.excerpt.length()
                        && start + matched < body.length()
                        && body.charAt(start + matched) == candidate.excerpt.charAt(matched)) matched++;
                // Compaction adds this suffix; it is not source text.
                int cut = body.indexOf("\n...[truncated]", start);
                if (cut >= start) matched = Math.min(matched, cut - start);
                retain(candidate, safePrefix(candidate.excerpt, matched));
            }
            // Batch JSON must survive intact. A truncated/invalid envelope grants no evidence.
            if (body.startsWith("{")) {
                try {
                    var rows = json.readTree(body).path("notes");
                    for (var row : rows) {
                        Candidate candidate =
                                candidates.get(row.path("citation_id").asText());
                        if (candidate == null
                                || !"read".equals(row.path("status").asText())) continue;
                        String excerpt = row.path("content").asText();
                        if (excerpt.equals(candidate.excerpt)) retain(candidate, safePrefix(excerpt, excerpt.length()));
                    }
                } catch (Exception ignored) {
                    /* No recoverable provenance from malformed JSON. */
                }
            }
        }
    }

    private void retain(Candidate c, String text) {
        if (text.isEmpty()) return;
        Map<String, Object> old = delivered.get(c.id);
        int oldLength = old == null ? 0 : String.valueOf(old.get("excerpt")).length();
        if (text.length() <= oldLength) return;
        int available = MAX_SNAPSHOT_CHARS - retained + oldLength;
        text = safePrefix(text, Math.min(text.length(), available));
        if (text.length() <= oldLength) return;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("citationId", c.id);
        row.put("runId", runId);
        row.put("noteId", c.note.getId());
        row.put("title", c.note.getTitle());
        if (c.note.getVersion() != null) row.put("sourceVersion", c.note.getVersion());
        row.put(
                "sourceUpdatedAt",
                c.note.getUpdatedAt() == null ? null : c.note.getUpdatedAt().toString());
        row.put("contentHash", sha256(Objects.toString(c.note.getContentMd(), "")));
        row.put("excerpt", text);
        row.put("excerptHash", sha256(text));
        row.put("startOffset", c.offset);
        row.put("endOffset", c.offset + text.length());
        row.put("headingPath", headingPath(c.note.getContentMd(), c.offset));
        row.put("expiresAt", expiresAt);
        delivered.put(c.id, row);
        retained += text.length() - oldLength;
    }

    synchronized List<Map<String, Object>> snapshots() {
        return new ArrayList<>(delivered.values());
    }

    synchronized List<Map<String, Object>> references() {
        return delivered.values().stream()
                .map(row -> {
                    Map<String, Object> ref = new LinkedHashMap<>();
                    for (String key : List.of("citationId", "runId", "noteId", "sourceVersion"))
                        if (row.containsKey(key)) ref.put(key, row.get(key));
                    return ref;
                })
                .toList();
    }

    synchronized String validate(String answer) {
        var matcher = Pattern.compile("\\[(E[0-9]+_[0-9]+|[0-9]+)]").matcher(answer);
        StringBuffer result = new StringBuffer();
        boolean invalid = false;
        while (matcher.find()) {
            String id = matcher.group(1);
            if (!delivered.containsKey(id)) {
                matcher.appendReplacement(result, "〔引用未核验〕");
                invalid = true;
            } else matcher.appendReplacement(result, java.util.regex.Matcher.quoteReplacement(matcher.group()));
        }
        matcher.appendTail(result);
        if (invalid) result.append("\n\n部分引用未对应本次实际交给模型的证据，已取消可点击标识；请核对答案中的相关结论。");
        return result.toString();
    }

    static String safePrefix(String text, int length) {
        int end = Math.max(0, Math.min(Math.min(length, MAX_EXCERPT), text.length()));
        if (end > 0
                && end < text.length()
                && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        return text.substring(0, end);
    }

    static String sha256(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static List<String> headingPath(String source, int offset) {
        String[] headings = new String[6];
        if (source == null) return List.of();
        for (String line :
                source.substring(0, Math.min(offset, source.length())).split("\n")) {
            var match = Pattern.compile("^(#{1,6})\\s+(.+)$").matcher(line);
            if (!match.matches()) continue;
            int level = match.group(1).length() - 1;
            headings[level] =
                    match.group(2).substring(0, Math.min(120, match.group(2).length()));
            Arrays.fill(headings, level + 1, 6, null);
        }
        return Arrays.stream(headings).filter(Objects::nonNull).toList();
    }

    private record Candidate(String id, String key, NoteDetailResponse note, int offset, String excerpt) {}
}
