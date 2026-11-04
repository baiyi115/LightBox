package com.natsu.lightbox.dto;

import lombok.Data;

/**
 * Display metadata. Null fields are left unchanged. These writes do not bump
 * the content version or updated_at, so they never conflict with an open editor.
 */
@Data
public class UpdateNoteMetaRequest {

    private Boolean pinned;
}
