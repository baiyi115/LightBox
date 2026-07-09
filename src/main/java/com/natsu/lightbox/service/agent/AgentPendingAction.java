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
    private Long userId;
    private String type;
    private Long noteId;
    private Long folderId;
    private String title;
    private String contentMd;
}
