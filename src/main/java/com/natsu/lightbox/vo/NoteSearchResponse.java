package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteSearchResponse {

    private Long noteId;
    private String title;
    private String icon;
    /** Keyword-centred snippet; matched terms are wrapped in {@code <em>}. */
    private String highlight;
    /** Ancestor page titles from the root down, joined with " / ". */
    private String path;

    private LocalDateTime updatedAt;
}
