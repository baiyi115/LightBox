package com.natsu.lightbox.security;

public enum UserStatus {
    ACTIVE,
    DISABLED;

    public static UserStatus from(String value) {
        if (value == null || value.isBlank()) {
            return ACTIVE;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ignored) {
            return DISABLED;
        }
    }
}
