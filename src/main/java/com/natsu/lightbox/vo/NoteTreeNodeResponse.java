package com.natsu.lightbox.vo;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteTreeNodeResponse {

    private Long id;
    private String title;
    private String icon;
    private Long parentId;
    private Integer sortOrder;

    @Builder.Default
    private List<NoteTreeNodeResponse> children = new ArrayList<>();
}
