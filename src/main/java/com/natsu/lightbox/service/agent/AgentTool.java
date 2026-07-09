package com.natsu.lightbox.service.agent;

import java.util.Map;

/**
 * Represents a Function Calling tool definition with JSON Schema.
 */
public record AgentTool(
    String name,
    String description,
    Map<String, Object> parameters
) {
    public static AgentTool of(String name, String description, Map<String, Object> parameters) {
        return new AgentTool(name, description, parameters);
    }
}
