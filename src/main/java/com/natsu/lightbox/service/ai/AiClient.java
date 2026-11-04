package com.natsu.lightbox.service.ai;

import com.natsu.lightbox.service.agent.AgentMessage;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public interface AiClient {

    List<String> recommendTags(String title, String contentPlain);

    String summarize(String title, String contentPlain);

    String chatWithTools(List<AgentMessage> messages, List<Map<String, Object>> tools);

    String transformText(String systemPrompt, String userMessage);

    String transformTextStream(String systemPrompt, String userMessage, Consumer<String> onChunk);

    String chatStream(List<AgentMessage> messages, List<Map<String, Object>> tools, Consumer<String> onChunk);

}
