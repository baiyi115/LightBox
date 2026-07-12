package com.natsu.lightbox.security;

public enum UserAccountType {
    NORMAL,
    DEMO_TEMPLATE,
    DEMO_SESSION;

    public static UserAccountType from(String value) {
        if (value == null || value.isBlank()) {
            return NORMAL;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return NORMAL;
        }
    }
}
