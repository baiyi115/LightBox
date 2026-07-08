package com.natsu.lightbox.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteSearchResponse {

    private Long noteId;
    private String title;
    private String highlight;
}

