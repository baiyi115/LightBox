package com.natsu.lightbox.vo;

import com.natsu.lightbox.entity.AgentRunEventEntity;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentRunEventResponse {

    private Long id;
    private Long runId;
    private Long seq;
    private String eventType;
    private String payloadJson;
    private LocalDateTime createdAt;

    public static AgentRunEventResponse from(AgentRunEventEntity entity) {
        if (entity == null) {
            return null;
        }
        return AgentRunEventResponse.builder()
                .id(entity.getId())
                .runId(entity.getRunId())
                .seq(entity.getSeq())
                .eventType(entity.getEventType())
                .payloadJson(entity.getPayloadJson())
                .createdAt(entity.getCreatedAt())
                .build();
    }
}
