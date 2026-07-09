package com.natsu.lightbox.service.agent;

/**
 * SSE event types for streaming agent interactions to the frontend.
 */
public record AgentEvent(
    String type,    // "thinking", "tool_call", "tool_result", "answer", "session_id", "error"
    String name,    // tool name (for tool_call / tool_result)
    String data     // event payload
) {
    public static AgentEvent thinking(String message) {
        return new AgentEvent("thinking", null, message);
    }

    public static AgentEvent toolCall(String name, String arguments) {
        return new AgentEvent("tool_call", name, arguments);
    }

    public static AgentEvent toolResult(String name, String result) {
        return new AgentEvent("tool_result", name, result);
    }

    public static AgentEvent answer(String text) {
        return new AgentEvent("answer", null, text);
    }

    public static AgentEvent sessionId(String sessionId) {
        return new AgentEvent("session_id", null, sessionId);
    }

    public static AgentEvent error(String message) {
        return new AgentEvent("error", null, message);
    }
}
