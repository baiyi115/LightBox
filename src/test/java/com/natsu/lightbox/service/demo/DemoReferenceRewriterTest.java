package com.natsu.lightbox.service.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DemoReferenceRewriterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final DemoReferenceRewriter rewriter = new DemoReferenceRewriter(objectMapper);

    @Test
    void rewriteMarkdownShouldReplaceInternalNoteLinksOnly() {
        String content = "[Welcome](/notes/10) and https://example.com/notes/10";

        String rewritten = rewriter.rewriteMarkdown(content, Map.of("note-10", 101L));

        assertThat(rewritten).isEqualTo("[Welcome](/notes/101) and https://example.com/notes/10");
    }

    @Test
    void rewriteMarkdownShouldRewriteImageUserPrefix() {
        String content = "![img](/api/public/files/note-images/7/2026/a.png)";

        String rewritten = rewriter.rewriteMarkdown(content, Map.of(), 99L);

        assertThat(rewritten).isEqualTo("![img](/api/public/files/note-images/99/2026/a.png)");
    }

    @Test
    void rewriteMetadataShouldReplaceKnownNoteAndFolderIdsRecursively() throws Exception {
        String metadata = "{\"references\":[{\"noteId\":10}],\"actions\":[{\"folderId\":2}],\"otherId\":10}";

        String rewritten = rewriter.rewriteMetadata(
            metadata, Map.of("note-10", 101L), Map.of("folder-2", 202L));
        JsonNode json = objectMapper.readTree(rewritten);

        assertThat(json.at("/references/0/noteId").asLong()).isEqualTo(101L);
        assertThat(json.at("/actions/0/folderId").asLong()).isEqualTo(202L);
        assertThat(json.get("otherId").asLong()).isEqualTo(10L);
    }

    @Test
    void rewriteMetadataShouldKeepMalformedJsonUnchanged() {
        assertThat(rewriter.rewriteMetadata("not-json", Map.of(), Map.of())).isEqualTo("not-json");
    }
}
