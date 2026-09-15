package com.natsu.lightbox.service.search.vector;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoteVectorChunk {
    private String id;
    private Long userId;
    private Long noteId;
    private Integer chunkIndex;
    private String title;
    private String text;
    private List<Float> vector;
}
