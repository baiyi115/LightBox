package com.natsu.lightbox.service.agent;

public record AgentEvent(
    String type,
    String id,
    String name,
    String data,
    Long runId,
    Long seq
) {
    public AgentEvent(String type, String id, String name, String data) {
        this(type, id, name, data, null, null);
    }

    public AgentEvent withRunSeq(Long runId, Long seq) {
        return new AgentEvent(this.type, this.id, this.name, this.data, runId, seq);
    }

    public static AgentEvent thinking(String message) {
        return new AgentEvent("thinking", null, null, message);
    }

    public static AgentEvent toolCall(String id, String name, String arguments) {
        return new AgentEvent("tool_call", id, name, arguments);
    }

    public static AgentEvent toolResult(String id, String name, String result) {
        return new AgentEvent("tool_result", id, name, result);
    }

    public static AgentEvent actionRequest(String toolCallId, String actionType, String data) {
        return new AgentEvent("action_request", toolCallId, actionType, data);
    }

    public static AgentEvent references(String data) {
        return new AgentEvent("references", null, null, data);
    }

    public static AgentEvent conversationId(Long conversationId) {
        return new AgentEvent("conversation_id", null, null, String.valueOf(conversationId));
    }

    public static AgentEvent answerDelta(String chunk) {
        return new AgentEvent("answer_delta", null, null, chunk);
    }

    public static AgentEvent answer(String text) {
        return new AgentEvent("answer", null, null, text);
    }

    public static AgentEvent sessionId(String sessionId) {
        return new AgentEvent("session_id", null, null, sessionId);
    }

    public static AgentEvent error(String message) {
        return new AgentEvent("error", null, null, message);
    }
}
