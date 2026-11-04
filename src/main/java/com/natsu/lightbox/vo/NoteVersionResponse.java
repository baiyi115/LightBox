package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * What a save returns: the committed version, so the editor can chain the next
 * CAS, plus the timestamps the note list shows. The content itself is what the
 * client just sent, so echoing it back would only double the response size.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteVersionResponse {

    private Long id;
    private String title;
    private Long version;
    private LocalDateTime updatedAt;
}
