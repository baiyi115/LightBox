package com.natsu.lightbox.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class SearchIndexRepairResponse {

    private int indexedNotes;
    private int removedDeletedNotes;
    private int aiPipelineQueuedNotes;
    private boolean aiRebuildRequested;
}
