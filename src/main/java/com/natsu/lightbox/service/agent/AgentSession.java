package com.natsu.lightbox.service.agent;

import java.util.ArrayList;
import java.util.List;

public class AgentSession {
    private String sessionId;
    private List<AgentMessage> messages = new ArrayList<>();
    private long createdAt = System.currentTimeMillis();
    private long lastAccessAt = System.currentTimeMillis();

    public AgentSession() {}

    public AgentSession(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public List<AgentMessage> getMessages() {
        return messages;
    }

    public void setMessages(List<AgentMessage> messages) {
        this.messages = messages;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public long getLastAccessAt() {
        return lastAccessAt;
    }

    public void setLastAccessAt(long lastAccessAt) {
        this.lastAccessAt = lastAccessAt;
    }

    public void addMessage(AgentMessage message) {
        this.messages.add(message);
        this.lastAccessAt = System.currentTimeMillis();
    }

    public void touch() {
        this.lastAccessAt = System.currentTimeMillis();
    }
}
