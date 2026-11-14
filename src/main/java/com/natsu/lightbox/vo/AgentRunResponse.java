package com.natsu.lightbox.vo;

import com.natsu.lightbox.entity.AgentRunEntity;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentRunResponse {

    private Long id;
    private Long conversationId;
    private Long userId;
    private String status;
    private String triggerType;
    private String inputQuery;
    private Long currentNoteId;
    private Long assistantMessageId;
    private String errorMessage;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static AgentRunResponse from(AgentRunEntity entity) {
        if (entity == null) {
            return null;
        }
        return AgentRunResponse.builder()
                .id(entity.getId())
                .conversationId(entity.getConversationId())
                .userId(entity.getUserId())
                .status(entity.getStatus())
                .triggerType(entity.getTriggerType())
                .inputQuery(entity.getInputQuery())
                .currentNoteId(entity.getCurrentNoteId())
                .assistantMessageId(entity.getAssistantMessageId())
                .errorMessage(entity.getErrorMessage())
                .startedAt(entity.getStartedAt())
                .finishedAt(entity.getFinishedAt())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }
}
