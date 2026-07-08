package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class AiSearchRequest {

    @NotBlank(message = "Question cannot be blank")
    private String question;
}
