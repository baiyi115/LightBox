package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Data;

@Data
public class CreateNoteRequest {

    @NotBlank(message = "Note title cannot be blank")
    @Size(max = 255, message = "Note title length must be less than or equal to 255")
    private String title;

    @NotNull(message = "Note content cannot be null")
    private String contentMd;


    private Long parentId;

    private Integer sortOrder;

    private Boolean pinned;

    private List<Long> tagIds;

    @Size(max = 16, message = "Page icon must be at most 16 characters")
    private String icon;

    @Size(max = 255, message = "Page cover must be at most 255 characters")
    private String cover;
}

