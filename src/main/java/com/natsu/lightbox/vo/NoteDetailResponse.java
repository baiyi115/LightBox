package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteDetailResponse {

    private Long id;
    private String title;
    private String contentMd;
    private String contentPlain;
    private Long folderId;
    private Long parentId;
    private Integer sortOrder;
    private Boolean pinned;
    private List<TagResponse> tags;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
}

