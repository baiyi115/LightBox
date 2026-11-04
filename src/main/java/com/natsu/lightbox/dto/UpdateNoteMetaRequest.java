package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Display metadata. Null fields are left unchanged; an empty string clears the
 * field. These writes do not bump the content version or updated_at, so they
 * never conflict with an open editor.
 */
@Data
public class UpdateNoteMetaRequest {

    private Boolean pinned;

    @Size(max = 16, message = "Page icon must be at most 16 characters")
    private String icon;

    @Size(max = 255, message = "Page cover must be at most 255 characters")
    private String cover;
}
