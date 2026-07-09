package com.natsu.lightbox.service.agent;

/**
 * Represents a tool call request from the LLM or a tool result sent back.
 */
public record AgentToolCall(
    String id,
    String name,
    String arguments,
    String result
) {
    public static AgentToolCall request(String id, String name, String arguments) {
        return new AgentToolCall(id, name, arguments, null);
    }

    public AgentToolCall withResult(String result) {
        return new AgentToolCall(id, name, arguments, result);
    }
}
