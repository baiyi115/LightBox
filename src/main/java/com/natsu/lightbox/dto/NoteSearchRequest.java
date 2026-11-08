package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class NoteSearchRequest {

    @NotBlank(message = "Keyword cannot be blank")
    private String keyword;

    @Min(value = 1, message = "Page number must be greater than 0")
    private int pageNum = 1;

    @Min(value = 1, message = "Page size must be greater than 0")
    private int pageSize = 10;

    /**
     * An exact total needs a second scan over every match, which dominates a
     * one-character LIKE search. A caller that only renders the first page (the
     * search dialog) skips it and gets {@code -1} in {@code total}; when the page
     * came back short the exact count is known anyway and is still filled in.
     */
    private boolean includeTotal = true;
}
