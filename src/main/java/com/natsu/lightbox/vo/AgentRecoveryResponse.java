package com.natsu.lightbox.vo;

import java.util.List;

public record AgentRecoveryResponse(
        AgentRunResponse run,
        long highWatermark,
        boolean eventsComplete,
        List<AgentActionRequestResponse> pendingActions) {}
