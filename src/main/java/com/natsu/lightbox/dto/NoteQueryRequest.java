package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

@Data
public class NoteQueryRequest {

    @Min(value = 1, message = "Page number must be greater than 0")
    private long pageNum = 1;

    @Min(value = 1, message = "Page size must be greater than 0")
    @Max(value = 100, message = "Page size must not exceed 100")
    private long pageSize = 10;

    private Long folderId;

    private Long tagId;

    private Boolean pinned;
}

