package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Positive;
import java.util.List;
import lombok.Data;

@Data
public class BatchDeleteTagsRequest {

    @NotEmpty(message = "Tag selection is required")
    private List<@Positive(message = "Tag id must be positive") Long> tagIds;
}
