package io.nncdevel.utcp.socket;

import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Finds and replaces {@code UTCP_ARG_<name>_UTCP_ARG} placeholders by scanning the text.
 *
 * <p>
 * A name has at least one character and contains no line terminator ({@code \n}, {@code \r}, {@code U+0085},
 * {@code U+2028}, {@code U+2029}). Placeholders are searched from left to right without overlapping, and a name ends at
 * the first {@code _UTCP_ARG} after its first character.
 */
final class ArgumentPlaceholders {

    private static final String PREFIX = "UTCP_ARG_";

    private static final String SUFFIX = "_UTCP_ARG";

    private ArgumentPlaceholders() {
    }

    /**
     * Replaces every placeholder in one pass; text that a replacement brings in is not scanned again.
     *
     * @param text the text with placeholders
     * @param replacement maps a placeholder name to its replacement, or to {@code null} to keep the placeholder
     * @return the text with the placeholders replaced
     */
    static String replace(String text, Function<String, @Nullable String> replacement) {
        StringBuilder sb = new StringBuilder(text.length());
        int copied = 0;
        Placeholder placeholder = find(text, 0);
        while (placeholder != null) {
            sb.append(text, copied, placeholder.start());
            String value = replacement.apply(placeholder.name());
            if (value == null) {
                value = text.substring(placeholder.start(), placeholder.end());
            }
            sb.append(value);
            copied = placeholder.end();
            placeholder = find(text, copied);
        }
        return sb.append(text, copied, text.length()).toString();
    }

    /**
     * Finds the first placeholder that starts at or after an index.
     *
     * @param text the text to search
     * @param from the index to start at
     * @return the placeholder, or {@code null} when there is none
     */
    static @Nullable Placeholder find(String text, int from) {
        int start = text.indexOf(PREFIX, from);
        while (start >= 0) {
            Placeholder placeholder = placeholderAt(text, start);
            if (placeholder != null) {
                return placeholder;
            }
            start = text.indexOf(PREFIX, start + 1);
        }
        return null;
    }

    /** Returns the placeholder that starts with the prefix at {@code start}, if its name is complete. */
    private static @Nullable Placeholder placeholderAt(String text, int start) {
        int nameStart = start + PREFIX.length();
        int nameEnd = text.indexOf(SUFFIX, nameStart + 1);
        if (nameEnd < 0 || containsLineTerminator(text, nameStart, nameEnd)) {
            return null;
        }
        return new Placeholder(start, nameEnd + SUFFIX.length(), text.substring(nameStart, nameEnd));
    }

    private static boolean containsLineTerminator(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            if (isLineTerminator(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isLineTerminator(char ch) {
        return ch == '\n' || ch == '\r' || ch == '\u0085' || ch == '\u2028' || ch == '\u2029';
    }

    /**
     * A placeholder found in a text.
     *
     * @param start the index of its first character
     * @param end the index after its last character
     * @param name the argument name between the prefix and the suffix
     */
    record Placeholder(int start, int end, String name) {
    }
}
