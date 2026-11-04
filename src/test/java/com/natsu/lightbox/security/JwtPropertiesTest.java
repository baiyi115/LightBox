package com.natsu.lightbox.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class JwtPropertiesTest {

    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void shouldRejectShortSecret() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret("short");

        var violations = validator.validate(properties);

        assertThat(violations).anySatisfy(violation -> assertThat(violation.getMessage())
                .isEqualTo("JWT secret must be at least 32 bytes"));
    }

    @Test
    void shouldAcceptStrongPlainTextSecret() {
        JwtProperties properties = new JwtProperties();
        properties.setSecret("lightbox-test-secret-key-32-bytes!!");

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(properties.resolvedSecretBytes()).hasSizeGreaterThanOrEqualTo(32);
    }

    @Test
    void shouldAcceptStrongBase64Secret() {
        JwtProperties properties = new JwtProperties();
        byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
        properties.setSecret(Base64.getEncoder().encodeToString(secret));

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(properties.resolvedSecretBytes()).containsExactly(secret);
    }
}
