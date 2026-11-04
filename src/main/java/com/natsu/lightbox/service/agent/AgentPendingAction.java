package com.natsu.lightbox.service.agent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentPendingAction {

    private String actionId;
    private String toolCallId;
    private Long userId;
    private String type;
    private Long conversationId;
    private Long runId;
    private Long assistantMessageId;
    private Long noteId;
    private Long parentId;
    private String title;
    private String contentMd;
    private Long expectedVersion;
    private String baseContentMd;
    private Long resultNoteId;
    private Long expiresAt;
}
