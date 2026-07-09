package com.natsu.lightbox.service;

import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Splits Markdown content into semantically coherent chunks for embedding.
 * Chunk boundaries: level-1/2 headings, then paragraph breaks.
 * Max chunk size: ~2000 chars (~512 tokens).
 */
@Component
public class MarkdownChunkingService {

    private static final int MAX_CHUNK_LENGTH = 2000;
    private static final int MIN_CHUNK_LENGTH = 100;

    public record Chunk(int index, String text) {}

    public List<Chunk> chunk(String title, String markdown) {
        List<Chunk> chunks = new ArrayList<>();
        if (!StringUtils.hasText(markdown)) {
            if (StringUtils.hasText(title)) {
                chunks.add(new Chunk(0, title));
            }
            return chunks;
        }

        String full = StringUtils.hasText(title)
            ? "# " + title + "\n\n" + markdown
            : markdown;

        List<String> sections = splitByHeadings(full);
        for (String section : sections) {
            if (section.length() <= MAX_CHUNK_LENGTH) {
                chunks.add(new Chunk(chunks.size(), section.trim()));
            } else {
                chunks.addAll(splitLongSection(chunks.size(), section));
            }
        }

        // merge tiny trailing chunks
        return mergeTinyChunks(chunks);
    }

    private List<String> splitByHeadings(String markdown) {
        List<String> sections = new ArrayList<>();
        String[] lines = markdown.split("\n", -1);
        StringBuilder current = new StringBuilder();

        for (String line : lines) {
            if ((line.startsWith("# ") || line.startsWith("## ")) && current.length() > MIN_CHUNK_LENGTH) {
                sections.add(current.toString());
                current = new StringBuilder();
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(line);
        }
        if (current.length() > 0) {
            sections.add(current.toString());
        }
        return sections;
    }

    private List<Chunk> splitLongSection(int startIndex, String section) {
        List<Chunk> chunks = new ArrayList<>();
        String[] paragraphs = section.split("\n\n", -1);
        StringBuilder current = new StringBuilder();
        int idx = startIndex;

        for (String paragraph : paragraphs) {
            if (current.length() + paragraph.length() > MAX_CHUNK_LENGTH && current.length() > MIN_CHUNK_LENGTH) {
                chunks.add(new Chunk(idx++, current.toString().trim()));
                current = new StringBuilder();
            }
            if (current.length() > 0) {
                current.append("\n\n");
            }
            current.append(paragraph);
        }
        if (current.length() > 0) {
            chunks.add(new Chunk(idx, current.toString().trim()));
        }
        return chunks;
    }

    private List<Chunk> mergeTinyChunks(List<Chunk> chunks) {
        if (chunks.size() <= 1) {
            return chunks;
        }
        List<Chunk> merged = new ArrayList<>();
        StringBuilder buf = new StringBuilder();
        int baseIdx = 0;

        for (Chunk chunk : chunks) {
            if (buf.length() + chunk.text().length() <= MAX_CHUNK_LENGTH) {
                if (buf.length() > 0) {
                    buf.append("\n\n");
                }
                buf.append(chunk.text());
            } else {
                if (buf.length() > 0) {
                    merged.add(new Chunk(baseIdx, buf.toString()));
                    baseIdx++;
                    buf = new StringBuilder();
                }
                buf.append(chunk.text());
            }
        }
        if (buf.length() > 0) {
            merged.add(new Chunk(baseIdx, buf.toString()));
        }
        return merged;
    }
}
