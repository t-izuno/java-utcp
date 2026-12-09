package io.nncdevel.utcp.openapi;

/**
 * Character rules used by more than one class of this package. The project does not use regular expressions in main
 * code, because tests and coverage cannot show that an expression is right; each rule here is plain code whose branches
 * tests reach. A rule with a single caller lives in that caller.
 */
final class TextUtils {

    private TextUtils() {
        throw new AssertionError("No instances");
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
     * Tells whether a character is an ASCII letter or digit.
     *
     * @param c the character
     * @return {@code true} for {@code A}-{@code Z}, {@code a}-{@code z}, and {@code 0}-{@code 9}
     */
    static boolean isAsciiAlphanumeric(char c) {
        return isAsciiLetter(c) || isAsciiDigit(c);
    }

    /**
     * Tells whether a character is an ASCII letter.
     *
     * @param c the character
     * @return {@code true} for {@code A}-{@code Z} and {@code a}-{@code z}
     */
    static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    /**
     * Tells whether a character is an ASCII digit. {@link Character#isDigit(char)} also accepts other scripts' digits.
     *
     * @param c the character
     * @return {@code true} for {@code 0}-{@code 9}
     */
    static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }
}
