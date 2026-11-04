package com.natsu.lightbox.common;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MarkdownUtilsTest {

    @Test
    void toPlainTextShouldRemoveMarkdownSyntax() {
        String markdown =
                """
            # Title
            This is **bold** text with a [link](https://example.com)
            and `code`.
            """;

        String plainText = MarkdownUtils.toPlainText(markdown);

        assertThat(plainText).contains("Title");
        assertThat(plainText).contains("bold");
        assertThat(plainText).contains("link");
        assertThat(plainText).doesNotContain("#");
        assertThat(plainText).doesNotContain("https://example.com");
    }

    @Test
    void toPlainTextShouldCleanMarkdownTables() {
        String markdown =
                """
            | 列 A | 列 B |
            | --- | --- |
            | 内容 | 值 |
            |||||
            """;

        String plainText = MarkdownUtils.toPlainText(markdown);

        assertThat(plainText).contains("列 A");
        assertThat(plainText).contains("内容");
        assertThat(plainText).doesNotContain("|");
        assertThat(plainText).doesNotContain("---");
    }
}
