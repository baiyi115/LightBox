package com.natsu.lightbox.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class FolderTreeNodeResponse {

    private Long id;
    private String name;
    private Long parentId;
    private Integer sortOrder;

    @Builder.Default
    private List<FolderTreeNodeResponse> children = new ArrayList<>();
}

