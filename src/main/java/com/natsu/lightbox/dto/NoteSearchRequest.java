package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class NoteSearchRequest {

    @NotBlank(message = "Keyword cannot be blank")
    @Size(max = 200, message = "Keyword must not exceed 200 characters")
    private String keyword;

    // The offset is computed as (pageNum - 1) * pageSize; without an upper
    // bound a large page number overflows and reaches MySQL as a negative
    // OFFSET. The cap also bounds the number of distinct cache keys.
    @Min(value = 1, message = "Page number must be greater than 0")
    @Max(value = 1000, message = "Page number must not exceed 1000")
    private int pageNum = 1;

    @Min(value = 1, message = "Page size must be greater than 0")
    @Max(value = 100, message = "Page size must not exceed 100")
    private int pageSize = 10;

    /**
     * An exact total needs a second scan over every match, which dominates a
     * one-character LIKE search. A caller that only renders the first page (the
     * search dialog) skips it and gets {@code -1} in {@code total}; when the page
     * came back short the exact count is known anyway and is still filled in.
     */
    private boolean includeTotal = true;
}
