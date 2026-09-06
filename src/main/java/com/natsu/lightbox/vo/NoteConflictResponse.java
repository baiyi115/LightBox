package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Attached to 409 responses when a note update loses a concurrent-write race,
 * so clients can surface the latest committed state without guessing.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteConflictResponse {

    private Long version;
    private LocalDateTime updatedAt;
}
