package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

@Component
public class DemoWorkspaceBaselineCodec {

    private final ObjectMapper objectMapper;

    public DemoWorkspaceBaselineCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String write(DemoWorkspaceBaseline baseline) {
        try {
            return objectMapper.writeValueAsString(baseline);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize Demo workspace baseline", ex);
        }
    }

    public DemoWorkspaceBaseline read(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, DemoWorkspaceBaseline.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid Demo workspace baseline", ex);
        }
    }
}
