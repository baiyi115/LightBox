package com.natsu.lightbox.service.agent;

import java.util.Map;

public record AgentTool(
    String name,
    String description,
    Map<String, Object> parameters
) {
    public static AgentTool of(String name, String description, Map<String, Object> parameters) {
        return new AgentTool(name, description, parameters);
    }
}
