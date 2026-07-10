package com.natsu.lightbox.vo;

import com.natsu.lightbox.service.agent.AgentPendingAction;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AgentActionRequestResponse {

    private String actionId;
    private String type;
    private String status;
    private Long noteId;
    private Long folderId;
    private String title;
    private String contentPreview;

    public static AgentActionRequestResponse from(AgentPendingAction action) {
        return AgentActionRequestResponse.builder()
            .actionId(action.getActionId())
            .type(action.getType())
            .status("pending")
            .noteId(action.getNoteId())
            .folderId(action.getFolderId())
            .title(action.getTitle())
            .contentPreview(preview(action.getContentMd()))
            .build();
    }

    private static String preview(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String normalized = value.replaceAll("\\s+", " ").trim();
        return normalized.length() > 180 ? normalized.substring(0, 180) + "..." : normalized;
    }
}
