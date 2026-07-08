package com.natsu.lightbox.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class RegisterRequest {

    @NotBlank(message = "Username cannot be blank")
    @Size(min = 3, max = 32, message = "Username length must be between 3 and 32")
    private String username;

    @NotBlank(message = "Password cannot be blank")
    @Size(min = 6, max = 64, message = "Password length must be between 6 and 64")
    private String password;

    @NotBlank(message = "Email cannot be blank")
    @Email(message = "Email format is invalid")
    private String email;
}

