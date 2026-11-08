package com.natsu.lightbox.config;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
public class CorsConfig {

    private final List<String> allowedOrigins;

    public CorsConfig(@Value("${lightbox.cors.allowed-origins:http://localhost:5173}") List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        // The page tree revalidates with a version ETag; without this a
        // cross-origin client (the Vite dev server, a split-domain deploy)
        // cannot read the header back and silently stops sending If-None-Match.
        configuration.setExposedHeaders(List.of(HttpHeaders.ETAG));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        // CORS is an API concern. Static assets must bypass it: a module script
        // sends an Origin header even when the app loads it from itself, and a
        // rejection there leaves the SPA shell blank.
        source.registerCorsConfiguration("/api/**", configuration);
        return request -> {
            CorsConfiguration resolved = source.getCorsConfiguration(request);
            if (resolved == null) {
                return null;
            }
            String origin = request.getHeader(HttpHeaders.ORIGIN);
            if (isSameHost(request, origin)) {
                resolved = new CorsConfiguration(resolved);
                resolved.addAllowedOrigin(origin);
            }
            return resolved;
        };
    }

    /**
     * The SPA is served by this application, so its requests carry its own origin. Behind a reverse
     * proxy, the scheme and port Spring sees differ from the public origin, which makes Spring's
     * same-origin check fail and would reject both module scripts and API writes. Matching the
     * origin's host to the request's host keeps any same-host deployment working without listing its
     * domain; every other origin still has to be listed in lightbox.cors.allowed-origins.
     */
    private boolean isSameHost(HttpServletRequest request, String origin) {
        if (origin == null || origin.isBlank() || "null".equalsIgnoreCase(origin)) {
            return false;
        }
        try {
            String originHost = URI.create(origin).getHost();
            return originHost != null && originHost.equalsIgnoreCase(request.getServerName());
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
