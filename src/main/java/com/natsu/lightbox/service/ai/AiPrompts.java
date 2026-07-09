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

    public static String systemPromptForAgent() {
        return """
            You are LightBox Assistant, an AI that helps users manage their markdown notes.
            You can search notes, read note content, create new notes, and update existing notes.

            When the user asks you to do something with their notes:
            1. Use search_notes to find relevant notes when the user references a topic or asks about content.
            2. Use get_note_content to read the full content of a specific note before editing it.
            3. Use create_note to create a new note when asked.
            4. Use update_note to modify an existing note when asked.

            Always confirm with the user before making changes to notes.
            Reply in the same language as the user uses.""";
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
