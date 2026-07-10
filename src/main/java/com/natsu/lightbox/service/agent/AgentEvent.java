package com.natsu.lightbox.service.agent;

public record AgentEvent(
    String type,
    String name,
    String data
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

    public static AgentEvent actionRequest(String actionType, String data) {
        return new AgentEvent("action_request", actionType, data);
    }

    public static AgentEvent references(String data) {
        return new AgentEvent("references", null, data);
    }

    public static AgentEvent conversationId(Long conversationId) {
        return new AgentEvent("conversation_id", null, String.valueOf(conversationId));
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
