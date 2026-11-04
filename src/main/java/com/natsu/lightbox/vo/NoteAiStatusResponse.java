package com.natsu.lightbox.vo;

import java.time.LocalDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Data;

/** Everything the inspector's AI block renders, in one poll-friendly response. */
@Data
@Builder
public class NoteAiStatusResponse {

    private String summary;
    private Boolean summaryStale;
    private LocalDateTime summaryGeneratedAt;
    private List<AsyncTaskResponse> tasks;
}
