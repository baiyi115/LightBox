package com.natsu.lightbox.security;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

@Data
@Validated
@Component
@ConfigurationProperties(prefix = "lightbox.security.login-rate-limit")
public class LoginRateLimitProperties {

    private boolean enabled = true;

    @Min(value = 1, message = "Login rate limit max failures must be at least 1")
    private int maxFailures = 5;

    private Duration lockTtl = Duration.ofMinutes(10);

    @AssertTrue(message = "Login rate limit lock TTL must be positive")
    public boolean isLockTtlPositive() {
        return lockTtl != null && !lockTtl.isZero() && !lockTtl.isNegative();
    }
}
