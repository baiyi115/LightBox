package com.natsu.lightbox.it;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.natsu.lightbox.mapper.DemoSessionMapper;
import com.natsu.lightbox.security.JwtTokenProvider;
import com.natsu.lightbox.security.LightBoxUserDetailsService;
import com.natsu.lightbox.security.TokenBlacklist;
import com.natsu.lightbox.security.UserTokenRevocationRegistry;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base class for authenticated MockMvc slices: mocks every collaborator of
 * the real JwtAuthenticationFilter and primes the happy path so a genuine
 * signed JWT passes the filter chain. Individual tests only need the service
 * mock for their controller.
 */
public abstract class AuthenticatedWebTest {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JwtTokenProvider tokenProvider;

    @MockitoBean
    protected LightBoxUserDetailsService userDetailsService;

    @MockitoBean
    protected TokenBlacklist tokenBlacklist;

    @MockitoBean
    protected UserTokenRevocationRegistry tokenRevocationRegistry;

    @MockitoBean
    protected DemoSessionMapper demoSessionMapper;

    protected void primeAuthHappyPath() {
        when(userDetailsService.loadUserByUsername(anyString()))
                .thenReturn(AuthTestFixtures.loginUser(1L, "natsu", "USER"));
        when(tokenBlacklist.isRevoked(any())).thenReturn(false);
        when(tokenRevocationRegistry.isRevoked(eq(1L), any(Instant.class))).thenReturn(false);
    }

    protected String authHeader() {
        primeAuthHappyPath();
        return "Bearer " + AuthTestFixtures.bearerToken(tokenProvider, 1L, "natsu", "USER");
    }
}
