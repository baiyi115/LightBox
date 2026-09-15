package com.natsu.lightbox.service.search.vector;

import java.util.ArrayList;
import java.util.List;
import org.springframework.util.StringUtils;

/**
 * Splits document plain text into semantic chunks with boundary-aware splitting
 * and sliding overlap for embedding generation.
 */
public class TextChunker {

    private final int chunkSize;
    private final int overlapSize;

    public TextChunker() {
        this(300, 40);
    }

    public TextChunker(int chunkSize, int overlapSize) {
        if (chunkSize <= 0) {
            throw new IllegalArgumentException("chunkSize must be positive");
        }
        if (overlapSize < 0 || overlapSize >= chunkSize) {
            throw new IllegalArgumentException("overlapSize must be >= 0 and < chunkSize");
        }
        this.chunkSize = chunkSize;
        this.overlapSize = overlapSize;
    }

    public record Chunk(int index, String text, int startOffset, int endOffset) {}

    public List<Chunk> split(String text) {
        if (!StringUtils.hasText(text)) {
            return List.of();
        }

        String normalized = text.trim();
        if (normalized.length() <= chunkSize) {
            return List.of(new Chunk(0, normalized, 0, normalized.length()));
        }

        List<Chunk> chunks = new ArrayList<>();
        int step = chunkSize - overlapSize;
        int index = 0;
        int start = 0;

        while (start < normalized.length()) {
            int end = Math.min(start + chunkSize, normalized.length());
            // Try to snap to sentence or line boundary within the last 30% of the window
            if (end < normalized.length()) {
                int boundary = findNaturalBoundary(normalized, start, end);
                if (boundary > start + (chunkSize / 2)) {
                    end = boundary;
                }
            }

            String chunkText = normalized.substring(start, end).trim();
            if (!chunkText.isEmpty()) {
                chunks.add(new Chunk(index++, chunkText, start, end));
            }

            if (end >= normalized.length()) {
                break;
            }
            start += step;
            if (start >= end) {
                start = end;
            }
        }

        return chunks;
    }

    private int findNaturalBoundary(String text, int start, int end) {
        // Look backwards from end for sentence/paragraph endings
        for (int i = end - 1; i >= start + (chunkSize / 2); i--) {
            char c = text.charAt(i);
            if (c == '\n' || c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == ';') {
                return i + 1;
            }
        }
        return end;
    }
}
