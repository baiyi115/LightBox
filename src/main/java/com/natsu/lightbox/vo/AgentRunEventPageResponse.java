package com.natsu.lightbox.vo;

import java.util.List;

public record AgentRunEventPageResponse(
        List<AgentRunEventResponse> events,
        long nextSeq,
        boolean hasMore,
        long highWatermark,
        boolean eventsComplete) {}
