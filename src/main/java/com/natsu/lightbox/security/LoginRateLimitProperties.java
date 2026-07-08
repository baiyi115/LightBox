package com.natsu.lightbox.security;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "lightbox.security.login-rate-limit")
public class LoginRateLimitProperties {

    private boolean enabled = true;
    private int maxFailures = 5;
    private Duration lockTtl = Duration.ofMinutes(10);
}
