package com.natsu.lightbox.service.agent;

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
