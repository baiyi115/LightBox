package com.natsu.lightbox.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfigurationSource;

class CorsConfigTest {

    private final CorsConfigurationSource source =
            new CorsConfig(List.of("http://localhost:5173")).corsConfigurationSource();

    @Test
    void allowsTheApplicationsOwnOriginBehindAProxy() {
        var request = apiRequest("https://lightbox.115215.xyz");

        var configuration = source.getCorsConfiguration(request);

        assertThat(configuration).isNotNull();
        assertThat(configuration.checkOrigin("https://lightbox.115215.xyz")).isEqualTo("https://lightbox.115215.xyz");
    }

    @Test
    void stillAllowsAConfiguredDevelopmentOrigin() {
        var request = apiRequest("http://localhost:5173");

        assertThat(source.getCorsConfiguration(request).checkOrigin("http://localhost:5173"))
                .isEqualTo("http://localhost:5173");
    }

    @Test
    void rejectsADifferentHost() {
        var request = apiRequest("https://evil.example");

        assertThat(source.getCorsConfiguration(request).checkOrigin("https://evil.example"))
                .isNull();
    }

    @Test
    void leavesStaticAssetsOutOfCorsProcessing() {
        var request = new MockHttpServletRequest("GET", "/assets/index-abc123.js");
        request.setServerName("lightbox.115215.xyz");
        request.addHeader("Origin", "https://lightbox.115215.xyz");

        assertThat(source.getCorsConfiguration(request)).isNull();
    }

    private MockHttpServletRequest apiRequest(String origin) {
        var request = new MockHttpServletRequest("POST", "/api/notes");
        // Tomcat reports the proxied host, while the scheme and port stay those of
        // the internal connection; only the host can be compared reliably here.
        request.setServerName("lightbox.115215.xyz");
        request.setServerPort(8088);
        request.setScheme("http");
        request.addHeader("Origin", origin);
        return request;
    }
}
