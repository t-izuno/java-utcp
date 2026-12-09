package io.nncdevel.utcp.spi;

/**
 * The rule that turns a manual name into the name the client registers it under.
 *
 * <p>
 * Every code point that is not a Unicode letter, a Unicode number (decimal digit, letter number, or other number), or
 * {@code _} becomes {@code _}; combining marks are replaced too. The manual name is the namespace of its variables
 * ({@code weather-api} + {@code API_KEY} reads {@code weather__api_API_KEY}), so the client, the OpenAPI conversion, and
 * other UTCP implementations must derive the same name from the same text to share configuration files and environment
 * variables.
 */
public final class ManualNames {

    private static final char REPLACEMENT = '_';

    private ManualNames() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Returns the normalized form of a manual name.
     *
     * @param name the name as written in a call template or a specification title
     * @return the name with every code point that {@link #isKept(int)} rejects replaced by {@code _}; the result has as
     *     many code points as {@code name}
     */
    public static String normalize(String name) {
        StringBuilder normalized = new StringBuilder(name.length());
        name.codePoints().forEach(c -> normalized.appendCodePoint(normalizedCodePoint(c)));
        return normalized.toString();
    }

    /**
     * Tests if a code point stays as it is in a normalized manual name.
     *
     * @param codePoint the code point
     * @return {@code true} for Unicode letters, Unicode numbers, and {@code _}
     */
    public static boolean isKept(int codePoint) {
        return Character.isLetter(codePoint) || isNumber(codePoint) || codePoint == REPLACEMENT;
    }

    private static int normalizedCodePoint(int codePoint) {
        if (isKept(codePoint)) {
            return codePoint;
        }
        return REPLACEMENT;
    }

    private static boolean isNumber(int codePoint) {
        int type = Character.getType(codePoint);
        return type == Character.DECIMAL_DIGIT_NUMBER || type == Character.LETTER_NUMBER
                || type == Character.OTHER_NUMBER;
    }
}
