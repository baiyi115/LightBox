package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * A versioned save. Pin state and tags have their own endpoints so an editor
 * holding a stale copy of them cannot overwrite a change made elsewhere.
 */
@Data
public class UpdateNoteRequest {

    @NotBlank(message = "Note title cannot be blank")
    @Size(max = 255, message = "Note title length must be less than or equal to 255")
    private String title;

    @NotNull(message = "Note content cannot be null")
    private String contentMd;

    private Long folderId;

    private Long parentId;

    private Integer sortOrder;

    @NotNull(message = "expectedVersion is required")
    private Long expectedVersion;
}
