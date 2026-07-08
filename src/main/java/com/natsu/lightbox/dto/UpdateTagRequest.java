package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateTagRequest {

    @NotBlank(message = "Tag name cannot be blank")
    @Size(max = 64, message = "Tag name length must be less than or equal to 64")
    private String name;

    @Size(max = 32, message = "Tag color length must be less than or equal to 32")
    private String color;
}

