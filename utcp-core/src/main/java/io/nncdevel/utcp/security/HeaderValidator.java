package io.nncdevel.utcp.security;

import io.nncdevel.utcp.exception.UtcpSecurityException;

/**
 * Validates header names and values before they are put on a request.
 *
 * <p>
 * Header names and values can come from manuals, variables, and tool arguments. A CR or LF in them would let the source
 * inject extra headers or split the request, so they are refused here instead of relying on the HTTP client.
 */
public final class HeaderValidator {

    private HeaderValidator() {
        throw new AssertionError("not instantiable");
    }

    /**
     * Checks a header name and its value.
     *
     * @param name the header name
     * @param value the header value
     * @throws UtcpSecurityException if the name is not a valid token or either part contains CR, LF, or NUL
     */
    public static void requireValid(String name, String value) {
        requireValidName(name);
        requireValidValue(name, value);
    }

    /**
     * Checks a header name.
     *
     * <p>
     * A name must be a non-empty token as defined by RFC 9110, section 5.6.2, which excludes CR, LF, spaces, and
     * separators such as {@code :}.
     *
     * @param name the header name
     * @throws UtcpSecurityException if the name is empty or contains a character outside the token set
     */
    public static void requireValidName(String name) {
        if (name.isEmpty()) {
            throw new UtcpSecurityException("Header name is empty");
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (isLineBreak(c)) {
                throw new UtcpSecurityException("Header name contains CR/LF");
            }
            if (!isTokenChar(c)) {
                throw new UtcpSecurityException("Header name contains an invalid character at index " + i);
            }
        }
    }

    /**
     * Checks a header value.
     *
     * @param name the header name, used in the error message only
     * @param value the header value
     * @throws UtcpSecurityException if the value contains CR, LF, or NUL
     */
    public static void requireValidValue(String name, String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (isLineBreak(c)) {
                throw new UtcpSecurityException("Value of header '" + safeName(name) + "' contains CR/LF");
            }
            if (c == '\0') {
                throw new UtcpSecurityException("Value of header '" + safeName(name) + "' contains NUL");
            }
        }
    }

    private static boolean isLineBreak(char c) {
        return c == '\r' || c == '\n';
    }

    private static boolean isTokenChar(char c) {
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
            return true;
        }
        return "!#$%&'*+-.^_`|~".indexOf(c) >= 0;
    }

    private static String safeName(String name) {
        StringBuilder sb = new StringBuilder(name.length());
        name.chars().forEach(c -> sb.append(safeChar(c)));
        return sb.toString();
    }

    private static char safeChar(int c) {
        if (Character.isISOControl(c)) {
            return '?';
        }
        return (char) c;
    }
}
