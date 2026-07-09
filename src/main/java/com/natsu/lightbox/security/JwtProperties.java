package com.natsu.lightbox.security;

import io.jsonwebtoken.io.Decoders;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import java.nio.charset.StandardCharsets;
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

    @AssertTrue(message = "JWT secret must be at least 32 bytes")
    public boolean isSecretStrongEnough() {
        return secret == null || secret.isBlank() || resolvedSecretBytes().length >= 32;
    }

    public byte[] resolvedSecretBytes() {
        try {
            return Decoders.BASE64.decode(secret);
        } catch (RuntimeException ex) {
            return secret.getBytes(StandardCharsets.UTF_8);
        }
    }
}
