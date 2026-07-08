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
}

