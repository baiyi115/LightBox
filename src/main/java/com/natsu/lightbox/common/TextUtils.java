package com.natsu.lightbox.common;

import org.springframework.util.StringUtils;

public final class TextUtils {

    private TextUtils() {
    }

    public static String summarize(String value, int maxLength) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        String normalized = value.replace('\n', ' ').trim();
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        return normalized.substring(0, maxLength) + "...";
    }
}