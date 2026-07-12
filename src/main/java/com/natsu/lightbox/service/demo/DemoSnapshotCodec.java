package com.natsu.lightbox.service.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.stereotype.Component;

@Component
public class DemoSnapshotCodec {

    private final ObjectMapper objectMapper;

    public DemoSnapshotCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String write(DemoWorkspaceSnapshot snapshot) {
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize Demo release", ex);
        }
    }

    public DemoWorkspaceSnapshot read(String snapshotJson) {
        try {
            return objectMapper.readValue(snapshotJson, DemoWorkspaceSnapshot.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Invalid Demo release snapshot", ex);
        }
    }

    public String checksum(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    public void verify(String snapshotJson, String expectedChecksum) {
        if (!checksum(snapshotJson).equalsIgnoreCase(expectedChecksum)) {
            throw new IllegalStateException("Demo release checksum mismatch");
        }
    }
}
