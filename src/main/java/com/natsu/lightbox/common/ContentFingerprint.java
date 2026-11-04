package com.natsu.lightbox.common;

import com.natsu.lightbox.entity.NoteEntity;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/**
 * SHA-256 of a note's title and plain text. Derived data (summary, AI tasks)
 * records the fingerprint it was built from, so "is it still current" is a
 * string comparison instead of a second copy of the content.
 */
public final class ContentFingerprint {

    /** U+0001 never appears in typed text, so ("ab", "c") and ("a", "bc") differ. */
    private static final char SEPARATOR = '\u0001';

    private ContentFingerprint() {
    }

    public static String of(String title, String contentPlain) {
        String raw = Objects.toString(title, "") + SEPARATOR + Objects.toString(contentPlain, "");
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            // Every JRE is required to ship SHA-256.
            throw new IllegalStateException(ex);
        }
    }

    public static String of(NoteEntity note) {
        return of(note.getTitle(), note.getContentPlain());
    }
}
