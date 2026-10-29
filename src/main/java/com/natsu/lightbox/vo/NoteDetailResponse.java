package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteDetailResponse {

    private Long id;
    private String title;
    private String contentMd;
    private String contentPlain;
    private String summary;
    private Boolean summaryStale;
    private LocalDateTime summaryGeneratedAt;
    private Long folderId;
    private Long parentId;
    private Integer sortOrder;
    private Boolean pinned;
    private Long version;
    private List<TagResponse> tags;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
}

