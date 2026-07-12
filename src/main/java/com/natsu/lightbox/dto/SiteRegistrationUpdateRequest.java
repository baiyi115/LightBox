package com.natsu.lightbox.dto;

import jakarta.validation.constraints.NotNull;

public record SiteRegistrationUpdateRequest(
    @NotNull Boolean registrationEnabled
) {
}
