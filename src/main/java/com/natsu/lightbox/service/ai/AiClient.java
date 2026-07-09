package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.service.agent.AgentMessage;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public interface AiClient {

    List<String> recommendTags(String title, String contentPlain);

    List<String> expandSearchKeywords(String question);

    List<String> extractSearchTopics(String question);

    String answerQuestion(String question, List<AiSearchReference> references);

    /**
     * Generate embedding vector for text.
     * @return float array with dimension matching the model (e.g. 1536).
     */
    float[] embed(String text);

    /**
     * Generate a concise summary of the given note content.
     */
    String summarize(String title, String contentPlain);

    /**
     * Extract representative keywords from note content.
     */
    List<String> extractKeywords(String title, String contentPlain);

    /**
     * Chat with Function Calling support. Returns the raw response content
     * which may be a JSON with tool_calls or plain text.
     */
    String chatWithTools(List<AgentMessage> messages, List<Map<String, Object>> tools);

    /**
     * Transform text using AI (rewrite, translate, expand, continue).
     * @param systemPrompt system-level instruction for the transformation
     * @param userMessage the text to transform
     * @return transformed text
     */
    String transformText(String systemPrompt, String userMessage);

    /**
     * Streaming chat with Function Calling support. Calls onChunk for each text delta.
     * @return the full accumulated response
     */
    String chatStream(List<AgentMessage> messages, List<Map<String, Object>> tools, Consumer<String> onChunk);

}
