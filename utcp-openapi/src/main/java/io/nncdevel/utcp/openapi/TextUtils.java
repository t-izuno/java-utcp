package io.nncdevel.utcp.openapi;

import java.util.ArrayList;
import java.util.List;

/**
 * Scans text character by character. The project does not use regular expressions in main code, because tests and
 * coverage cannot show that an expression is right; each rule here is plain code whose branches tests reach.
 */
final class TextUtils {

    /** The most digits an array index may have, so that it always fits an {@code int}. */
    static final int MAX_INDEX_DIGITS = 9;

    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;

    private static final int ZERO_WIDTH_JOINER = 0x200D;

    private static final int NEXT_LINE = 0x85;

    private static final int LINE_SEPARATOR = 0x2028;

    private static final int PARAGRAPH_SEPARATOR = 0x2029;

    private static final int STATUS_CODE_LENGTH = 3;

    private TextUtils() {
        throw new AssertionError("No instances");
    }

    /**
     * Replaces every code point that is not a Unicode word character with {@code _}, one {@code _} per code point.
     *
     * @param text the text
     * @return the text with only word characters and {@code _}
     * @see #isWordCodePoint(int)
     */
    static String replaceNonWordCodePoints(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            if (isWordCodePoint(codePoint)) {
                sb.appendCodePoint(codePoint);
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    /**
     * Tells whether a code point is a Unicode word character: alphabetic, a mark, a decimal digit, connector
     * punctuation such as {@code _}, or a join control (the Unicode Technical Standard #18 definition of {@code \w}).
     *
     * @param codePoint the code point
     * @return {@code true} for a word character
     */
    static boolean isWordCodePoint(int codePoint) {
        if (Character.isAlphabetic(codePoint) || codePoint == ZERO_WIDTH_NON_JOINER
                || codePoint == ZERO_WIDTH_JOINER) {
            return true;
        }
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK,
                    Character.DECIMAL_DIGIT_NUMBER, Character.CONNECTOR_PUNCTUATION ->
                true;
            default -> false;
        };
    }

    /**
     * Replaces each run of characters other than ASCII letters and digits with a single {@code _}.
     *
     * @param text the text
     * @return the text with only ASCII letters, digits, and single {@code _} between them
     */
    static String replaceNonAlphanumericRuns(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean inRun = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isAsciiAlphanumeric(c)) {
                sb.append(c);
                inRun = false;
            } else if (!inRun) {
                sb.append('_');
                inRun = true;
            }
        }
        return sb.toString();
    }

    /**
     * Removes leading and trailing {@code _}.
     *
     * @param text the text
     * @return the text without {@code _} at either end
     */
    static String trimUnderscores(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && text.charAt(start) == '_') {
            start++;
        }
        while (end > start && text.charAt(end - 1) == '_') {
            end--;
        }
        return text.substring(start, end);
    }

    /**
     * Tells whether a text is an explicit success status code: {@code 2} followed by two ASCII digits.
     *
     * @param text the text
     * @return {@code true} for {@code 200} to {@code 299}
     */
    static boolean isSuccessStatusCode(String text) {
        return text.length() == STATUS_CODE_LENGTH && text.charAt(0) == '2' && isAsciiDigit(text.charAt(1))
                && isAsciiDigit(text.charAt(2));
    }

    /**
     * Tells whether a JSON Pointer token is an array index that fits an {@code int}: {@code 0}, or up to
     * {@value #MAX_INDEX_DIGITS} ASCII digits without a leading zero.
     *
     * @param token the token
     * @return {@code true} for an index
     */
    static boolean isArrayIndex(String token) {
        if (token.isEmpty() || token.length() > MAX_INDEX_DIGITS) {
            return false;
        }
        if (token.charAt(0) == '0') {
            return token.length() == 1;
        }
        return isAsciiDigits(token, 0);
    }

    /**
     * Tells whether a text starts with a URI scheme and a colon: an ASCII letter, then ASCII letters, digits,
     * {@code +}, {@code .}, or {@code -}, then {@code :}. The text after the colon must hold no line terminator.
     *
     * @param text the text
     * @return {@code true} when the text is an absolute URI on one line
     */
    static boolean hasScheme(String text) {
        if (text.isEmpty() || !isAsciiLetter(text.charAt(0))) {
            return false;
        }
        int i = 1;
        while (i < text.length() && isSchemeCharacter(text.charAt(i))) {
            i++;
        }
        if (i == text.length() || text.charAt(i) != ':') {
            return false;
        }
        return hasNoLineTerminator(text, i + 1);
    }

    /**
     * Splits a text at every separator. Empty parts are kept, including leading and trailing ones, so the result has
     * one more element than the text has separators.
     *
     * @param text the text
     * @param separator the separator
     * @return the parts, at least one
     */
    static List<String> splitAll(String text, char separator) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        int next = text.indexOf(separator);
        while (next >= 0) {
            parts.add(text.substring(start, next));
            start = next + 1;
            next = text.indexOf(separator, start);
        }
        parts.add(text.substring(start));
        return parts;
    }

    /**
     * Returns the text before the first separator.
     *
     * @param text the text
     * @param separator the separator
     * @return the text before the separator, or the whole text when it has none
     */
    static String beforeFirst(String text, char separator) {
        int index = text.indexOf(separator);
        if (index < 0) {
            return text;
        }
        return text.substring(0, index);
    }

    /**
     * Tells whether a character ends a line: LF, CR, NEL, LINE SEPARATOR, or PARAGRAPH SEPARATOR.
     *
     * @param c the character
     * @return {@code true} for a line terminator
     */
    static boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == NEXT_LINE || c == LINE_SEPARATOR || c == PARAGRAPH_SEPARATOR;
    }

    private static boolean hasNoLineTerminator(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (isLineTerminator(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSchemeCharacter(char c) {
        return isAsciiAlphanumeric(c) || c == '+' || c == '.' || c == '-';
    }

    private static boolean isAsciiDigits(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (!isAsciiDigit(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlphanumeric(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c);
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
