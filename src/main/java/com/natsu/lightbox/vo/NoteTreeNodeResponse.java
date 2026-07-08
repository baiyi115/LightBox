package com.natsu.lightbox.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class NoteTreeNodeResponse {

    private Long id;
    private String title;
    private Long parentId;
    private Long folderId;
    private Integer sortOrder;

    @Builder.Default
    private List<NoteTreeNodeResponse> children = new ArrayList<>();
}
