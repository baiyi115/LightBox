package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AgentMessageResponse {

    private Long id;
    private Long conversationId;
    private String role;
    private String content;
    private String status;
    private String toolName;
    private String metadataJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
