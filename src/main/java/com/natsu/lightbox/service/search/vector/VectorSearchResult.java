package com.natsu.lightbox.service.search.vector;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class VectorSearchResult {
    private Long noteId;
    private Integer chunkIndex;
    private String title;
    private String text;
    private double score;
}
