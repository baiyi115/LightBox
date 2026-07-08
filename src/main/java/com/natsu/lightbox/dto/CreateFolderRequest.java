package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateFolderRequest {

    @NotBlank(message = "Folder name cannot be blank")
    @Size(max = 64, message = "Folder name length must be less than or equal to 64")
    private String name;

    private Long parentId;

    private Integer sortOrder;
}

