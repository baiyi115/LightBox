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

    float[] embed(String text);

    String summarize(String title, String contentPlain);

    List<String> extractKeywords(String title, String contentPlain);

    String chatWithTools(List<AgentMessage> messages, List<Map<String, Object>> tools);

    String transformText(String systemPrompt, String userMessage);

    String chatStream(List<AgentMessage> messages, List<Map<String, Object>> tools, Consumer<String> onChunk);

}
