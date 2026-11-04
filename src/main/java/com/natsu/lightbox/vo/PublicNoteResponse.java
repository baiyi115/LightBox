package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class PublicNoteResponse {

    private Long id;
    private String title;
    private String icon;
    private String cover;
    private String contentMd;
    private String contentPlain;
    private List<TagResponse> tags;
    private LocalDateTime updatedAt;
}
