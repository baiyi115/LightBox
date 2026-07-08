package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;
import lombok.Data;

@Data
public class BindNoteTagsRequest {

    @NotEmpty(message = "Tag id list cannot be empty")
    private List<Long> tagIds;
}

