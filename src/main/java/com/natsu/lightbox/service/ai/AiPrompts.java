package com.natsu.lightbox.service.ai;

import java.util.List;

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
            Rewrite the user''s note search question into 1 to 3 short search keywords.
            Return only a JSON array of strings, for example:
            ["Spring Boot","JWT","authentication"]

            Question:
            %s
            """.formatted(question);
    }

    public static String searchTopics(String question) {
        return """
            Extract 1 to 2 core knowledge topics from the user''s question.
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
            Reply in the same language as the user''s question.

            Question:
            %s

            References:
            %s
            """.formatted(question, context);
    }

    public static String summarize(String title, String contentPlain) {
        return """
            Write a concise, single-paragraph summary (2-4 sentences) of the following note.
            Focus on the key points and main takeaways.
            Reply with only the summary text, no extra commentary.

            Title:
            %s

            Content:
            %s
            """.formatted(title, contentPlain);
    }

    public static String extractKeywords(String title, String contentPlain) {
        return """
            Extract 3 to 5 representative keywords or key phrases from the note below.
            These should be useful for search and categorization.
            Return only a JSON array of strings, for example:
            ["REST API","authentication","middleware"]

            Title:
            %s

            Content:
            %s
            """.formatted(title, contentPlain);
    }

    public static String operateSystemPrompt(String operation) {
        return switch (operation) {
            case "rewrite" ->
                "You are a professional text editor. Rewrite text to be clearer and more engaging. Preserve original meaning and language. Output ONLY the rewritten text.";
            case "translate" ->
                "You are a professional translator. Translate text accurately. Output ONLY the translated text.";
            case "expand" ->
                "You are a creative writer. Expand text with more detail and examples while keeping the same tone and language. Output ONLY the expanded text.";
            case "continue" ->
                "You are a creative writer. Continue writing from where the text leaves off, same style and language. Output ONLY the continuation.";
            case "summarize" ->
                "You are a professional editor. Summarize the text into a concise paragraph capturing its key points. Keep the same language. Output ONLY the summary.";
            default -> throw new IllegalArgumentException("Unknown operation: " + operation);
        };
    }

    public static String operateUserPrompt(String operation, String text, String targetLang) {
        return switch (operation) {
            case "rewrite" -> rewriteSelection(text);
            case "translate" -> translateSelection(text, targetLang != null ? targetLang : "English");
            case "expand" -> expandSelection(text);
            case "continue" -> continueWriting(text);
            case "summarize" -> summarizeSelection(text);
            default -> throw new IllegalArgumentException("Unknown operation: " + operation);
        };
    }

    public static String rewriteSelection(String selectedText) {
        return """
            Rewrite the following text to be clearer, more professional, and more engaging.
            Preserve the original meaning and language. Output only the rewritten text, no explanations.

            Text:
            %s
            """.formatted(selectedText);
    }

    public static String translateSelection(String selectedText, String targetLang) {
        return """
            Translate the following text to %s.
            Output only the translated text, no explanations or additional commentary.

            Text:
            %s
            """.formatted(targetLang, selectedText);
    }

    public static String expandSelection(String selectedText) {
        return """
            Expand the following text by adding more detail, examples, or elaboration.
            Keep the same tone and language. Output only the expanded text, no explanations.

            Text:
            %s
            """.formatted(selectedText);
    }

    public static String continueWriting(String selectedText) {
        return """
            Continue writing from where the following text leaves off.
            Maintain the same style, tone, and language. Output only the continuation text, no explanations.

            Text:
            %s
            """.formatted(selectedText);
    }

    public static String summarizeSelection(String selectedText) {
        return """
            Summarize the following text into a concise paragraph that captures its key points.
            Keep the same language as the source. Output only the summary, no explanations.

            Text:
            %s
            """.formatted(selectedText);
    }
}