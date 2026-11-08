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
    private String icon;
    private String cover;
    private String contentMd;
    private String summary;
    private Boolean summaryStale;
    private LocalDateTime summaryGeneratedAt;
    private Long parentId;
    private Integer sortOrder;
    private Boolean pinned;
    private Long version;
    private List<TagResponse> tags;
    /** Embedded so opening a note needs one request rather than two. */
    private NoteShareResponse share;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime deletedAt;
}
