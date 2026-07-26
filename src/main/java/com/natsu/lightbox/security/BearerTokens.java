package com.natsu.lightbox.security;

/**
 * Small helper for extracting a raw JWT from an HTTP {@code Authorization: Bearer <token>}
 * header value. Centralizes the prefix handling shared by the auth filter and controllers.
 */
public final class BearerTokens {

    private static final String PREFIX = "Bearer ";

    private BearerTokens() {
    }

    /**
     * Returns the token following the {@code "Bearer "} prefix, or {@code null} when the
     * header is missing or not a bearer credential.
     */
    public static String strip(String authorizationHeader) {
        if (authorizationHeader != null && authorizationHeader.startsWith(PREFIX)) {
            return authorizationHeader.substring(PREFIX.length());
        }
        return null;
    }
}
