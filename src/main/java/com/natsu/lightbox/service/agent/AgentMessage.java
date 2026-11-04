package com.natsu.lightbox.service.agent;

import java.util.List;

public class AgentMessage {
    private String role;
    private String content;
    private String toolCallId;
    private String toolCallName;
    private List<AgentToolCall> toolCalls;

    public AgentMessage() {}

    public static AgentMessage system(String content) {
        AgentMessage m = new AgentMessage();
        m.role = "system";
        m.content = content;
        return m;
    }

    public static AgentMessage user(String content) {
        AgentMessage m = new AgentMessage();
        m.role = "user";
        m.content = content;
        return m;
    }

    public static AgentMessage assistant(String content) {
        AgentMessage m = new AgentMessage();
        m.role = "assistant";
        m.content = content;
        return m;
    }

    public static AgentMessage assistantWithToolCalls(List<AgentToolCall> toolCalls) {
        AgentMessage m = new AgentMessage();
        m.role = "assistant";
        m.toolCalls = toolCalls;
        return m;
    }

    public static AgentMessage tool(String toolCallId, String name, String result) {
        AgentMessage m = new AgentMessage();
        m.role = "tool";
        m.toolCallId = toolCallId;
        m.toolCallName = name;
        m.content = result;
        return m;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getToolCallId() {
        return toolCallId;
    }

    public void setToolCallId(String toolCallId) {
        this.toolCallId = toolCallId;
    }

    public String getToolCallName() {
        return toolCallName;
    }

    public void setToolCallName(String toolCallName) {
        this.toolCallName = toolCallName;
    }

    public List<AgentToolCall> getToolCalls() {
        return toolCalls;
    }

    public void setToolCalls(List<AgentToolCall> toolCalls) {
        this.toolCalls = toolCalls;
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }
}
