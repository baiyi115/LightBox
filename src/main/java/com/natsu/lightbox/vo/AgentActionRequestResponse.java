package com.natsu.lightbox.vo;

import com.natsu.lightbox.service.agent.AgentPendingAction;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AgentActionRequestResponse {

    private String actionId;
    private String toolCallId;
    private String type;
    private String status;
    private Long runId;
    private Long noteId;
    private Long parentId;
    private String title;
    private String contentPreview;
    private String contentMd;
    private String baseContentMd;
    private Long expectedVersion;
    private Long expiresAt;

    public static AgentActionRequestResponse from(AgentPendingAction action) {
        return AgentActionRequestResponse.builder()
                .actionId(action.getActionId())
                .toolCallId(action.getToolCallId())
                .type(action.getType())
                .status("pending")
                .runId(action.getRunId())
                .noteId(action.getNoteId())
                .parentId(action.getParentId())
                .title(action.getTitle())
                .contentPreview(preview(action.getContentMd()))
                .contentMd(action.getContentMd())
                .baseContentMd(action.getBaseContentMd())
                .expectedVersion(action.getExpectedVersion())
                .expiresAt(action.getExpiresAt())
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
