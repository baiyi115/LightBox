package com.natsu.lightbox.service.agent;

/** UTF-16 offsets match Java strings; boundaries never split a surrogate pair. */
final class AgentTextPage {
    private AgentTextPage() {}

    static String render(String source, int offset, String label, AgentContextBudget budget) {
        String text = source == null ? "" : source;
        validateOffset(text, offset);
        int low = offset;
        int high = text.length();
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (budget.estimateTokens(page(text, offset, middle, label)) <= budget.maxToolResultTokens()) low = middle;
            else high = middle - 1;
        }
        if (low > offset
                && low < text.length()
                && Character.isHighSurrogate(text.charAt(low - 1))
                && Character.isLowSurrogate(text.charAt(low))) low--;
        if (low == offset && offset < text.length())
            throw new IllegalArgumentException("Tool budget too small for this page header");
        return page(text, offset, low, label);
    }

    static void validateOffset(String text, int offset) {
        if (offset < 0
                || offset > text.length()
                || (offset > 0
                        && offset < text.length()
                        && Character.isLowSurrogate(text.charAt(offset))
                        && Character.isHighSurrogate(text.charAt(offset - 1)))) {
            throw new InvalidOffsetException();
        }
    }

    static final class InvalidOffsetException extends IllegalArgumentException {
        InvalidOffsetException() {
            super("Invalid offset; use the returned next_offset");
        }
    }

    private static String page(String text, int offset, int end, String label) {
        return label + " offset=" + offset + " next_offset=" + (end < text.length() ? end : "null")
                + " has_more=" + (end < text.length()) + " total_chars=" + text.length()
                + "\nNote content: " + text.substring(offset, end);
    }
}
