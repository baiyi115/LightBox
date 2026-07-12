package com.natsu.lightbox.security;

public enum UserRole {
    USER,
    ADMIN,
    DEMO;

    public static UserRole from(String value) {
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
