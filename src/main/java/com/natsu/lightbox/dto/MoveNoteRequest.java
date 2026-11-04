package com.natsu.lightbox.dto;

import lombok.Data;

/**
 * Where a page should sit in the tree. {@code parentId} selects the branch and
 * {@code beforeId} the spot among its siblings; a null {@code beforeId} appends.
 */
@Data
public class MoveNoteRequest {

    private Long parentId;

    private Long beforeId;
}
