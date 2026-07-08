package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteSummaryResponse {

    private Long id;
    private String title;
    private Long folderId;
    private Long parentId;
    private Integer sortOrder;
    private Boolean pinned;
    private List<TagResponse> tags;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
}

