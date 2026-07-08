package com.natsu.lightbox.service.ai;

import java.util.List;

/**
 * Prompt templates for AI note features. Each method builds a user prompt from
 * the given parameters; keeping them together avoids one boilerplate class per prompt.
 */
public final class AiPrompts {

    private AiPrompts() {
    }

    public static String tag(String title, String contentPlain) {
        return """
            You are a note tagging assistant.
            Based on the note title and content below, recommend 3 to 5 concise, specific, non-duplicated tags.
            Return only a JSON array of strings, for example:
            ["Java","Spring Boot","Elasticsearch"]

            Title:
            %s

            Content:
            %s
            """.formatted(title, contentPlain);
    }

    public static String searchKeywords(String question) {
        return """
            Rewrite the user's note search question into 1 to 3 short search keywords.
            Return only a JSON array of strings, for example:
            ["Spring Boot","JWT","authentication"]

            Question:
            %s
            """.formatted(question);
    }

    public static String searchTopics(String question) {
        return """
            Extract 1 to 2 core knowledge topics from the user's question.
            Return JSON array only. Example: ["Spring Security", "JWT"]
            Question:
            %s
            """.formatted(question);
    }

    public static String searchAnswer(String question, List<AiSearchReference> references) {
        StringBuilder context = new StringBuilder();
        for (int i = 0; i < references.size(); i++) {
            AiSearchReference reference = references.get(i);
            context.append('[')
                .append(i + 1)
                .append("] ")
                .append(reference.title())
                .append('\n')
                .append(reference.excerpt())
                .append("\n\n");
        }

        return """
            Answer the user's question using only the note references below.
            Keep the answer concise and accurate.
            Cite supporting references in the answer with [1], [2] style markers.
            If the references do not contain enough information, state that directly.
            Reply in the same language as the user's question.

            Question:
            %s

            References:
            %s
            """.formatted(question, context);
    }
}
