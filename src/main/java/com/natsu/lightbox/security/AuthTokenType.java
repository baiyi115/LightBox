package com.natsu.lightbox.security;

public enum AuthTokenType {
    USER,
    DEMO,
    TEMPLATE;

    public static AuthTokenType from(String value) {
        if (value == null || value.isBlank()) {
            return USER;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return USER;
        }
    }
}
