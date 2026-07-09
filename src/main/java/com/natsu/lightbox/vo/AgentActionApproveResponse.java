package com.natsu.lightbox.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class AgentActionApproveResponse {

    private String actionId;
    private String type;
    private Long noteId;
}
