package com.natsu.lightbox.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.natsu.lightbox.security.LoginRateLimitProperties;
import com.natsu.lightbox.service.storage.MinioProperties;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ConfigurationPropertiesValidationTest {

    private Validator validator;

    @BeforeEach
    void setUp() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void minioPropertiesShouldRequireConnectionSettings() {
        MinioProperties properties = new MinioProperties(" ", null, " ", " ", " ", null, 0);

        var messages = validator.validate(properties).stream()
                .map(violation -> violation.getMessage())
                .toList();

        assertThat(messages)
                .contains(
                        "MinIO endpoint cannot be blank",
                        "MinIO access key cannot be blank",
                        "MinIO secret key cannot be blank",
                        "MinIO bucket cannot be blank");
    }

    @Test
    void minioPropertiesShouldAcceptValidSettingsAndApplyDefaults() {
        MinioProperties properties =
                new MinioProperties("http://127.0.0.1:9000", null, "access", "secret", "lightbox", null, 0);

        assertThat(validator.validate(properties)).isEmpty();
        assertThat(properties.publicUrl()).isEqualTo(properties.endpoint());
        assertThat(properties.imagePrefix()).isEqualTo("note-images");
        assertThat(properties.maxFileSize()).isEqualTo(5 * 1024 * 1024);
    }

    @Test
    void loginRateLimitPropertiesShouldRejectInvalidLimits() {
        LoginRateLimitProperties properties = new LoginRateLimitProperties();
        properties.setMaxFailures(0);
        properties.setLockTtl(Duration.ZERO);

        var messages = validator.validate(properties).stream()
                .map(violation -> violation.getMessage())
                .toList();

        assertThat(messages)
                .contains(
                        "Login rate limit max failures must be at least 1",
                        "Login rate limit lock TTL must be positive");
    }
}
