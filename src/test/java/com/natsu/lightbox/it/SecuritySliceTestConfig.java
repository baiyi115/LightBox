package com.natsu.lightbox.it;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.natsu.lightbox.security.JwtAuthenticationEntryPoint;
import com.natsu.lightbox.security.JwtTokenProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

/**
 * Shared bean wiring for @WebMvcTest slices: a fixed-secret JwtTokenProvider
 * plus the real entry point so 401 responses keep their JSON contract. The
 * security filter chain itself comes from importing SecurityConfig.
 */
@TestConfiguration
@EnableWebSecurity
public class SecuritySliceTestConfig {

    @Bean
    JwtTokenProvider jwtTokenProvider() {
        return AuthTestFixtures.tokenProvider();
    }

    @Bean
    JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint() {
        return new JwtAuthenticationEntryPoint(new ObjectMapper());
    }
}
