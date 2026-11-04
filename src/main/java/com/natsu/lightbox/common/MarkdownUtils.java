package com.natsu.lightbox.common;

public final class MarkdownUtils {

    private MarkdownUtils() {}

    public static String toPlainText(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        return markdown.replaceAll("(?m)^\\s*\\|?(?:\\s*:?-{3,}:?\\s*\\|)+\\s*$", " ")
                .replaceAll("```", " ")
                .replaceAll("`", " ")
                .replaceAll("!\\[[^\\]]*]\\([^)]*\\)", " ")
                .replaceAll("\\[([^\\]]+)]\\([^)]*\\)", "$1")
                .replaceAll("<[^>]+>", " ")
                .replaceAll("\\|{2,}", " ")
                .replace('|', ' ')
                .replaceAll("[#>*_~\\-]", " ")
                .replaceAll("\\r?\\n", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
