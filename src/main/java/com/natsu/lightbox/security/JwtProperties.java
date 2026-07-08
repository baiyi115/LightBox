package com.natsu.lightbox.security;

import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Data
@Validated
@ConfigurationProperties(prefix = "lightbox.security.jwt")
public class JwtProperties {

    @NotBlank
    private String secret;

    private Duration accessTokenTtl = Duration.ofHours(12);
}

