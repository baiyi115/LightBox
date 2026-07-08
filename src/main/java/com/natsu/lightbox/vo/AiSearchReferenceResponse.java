package com.natsu.lightbox.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiSearchReferenceResponse {

    private Integer index;
    private Long noteId;
    private String title;
    private String excerpt;
}
