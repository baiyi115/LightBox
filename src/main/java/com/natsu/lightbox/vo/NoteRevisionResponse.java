package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteRevisionResponse {

    private Long id;
    private Integer versionNo;
    private String title;
    private String excerpt;
    private String contentMd;
    private String contentPlain;
    private Long folderId;
    private Long parentId;
    private Integer sortOrder;
    private Boolean pinned;
    private LocalDateTime createdAt;
}
