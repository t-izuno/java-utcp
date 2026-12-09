package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Determines the base URL of the operations: the {@code servers} of OpenAPI 3.x, or {@code host}, {@code basePath} and
 * {@code schemes} of OpenAPI 2.0. Relative URLs are resolved against the URL the document was read from.
 */
final class ServerUrlConverter {

    private static final String HTTPS = "https";

    private static final int NEXT_LINE = 0x85;

    private static final int LINE_SEPARATOR = 0x2028;

    private static final int PARAGRAPH_SEPARATOR = 0x2029;

    private final @Nullable URI specUrl;

    /**
     * Creates the resolver.
     *
     * @param specUrl the absolute URL the document was read from, or {@code null} when unknown
     */
    ServerUrlConverter(@Nullable URI specUrl) {
        this.specUrl = specUrl;
    }

    /**
     * Returns the base URL of an OpenAPI 3.x operation. The first server of the operation, else of the path item, else
     * of the document is used; server variables are replaced with their {@code default}. Without servers, the
     * specification defines the default server URL as {@code /}.
     *
     * @param serverLists the {@code servers} arrays from the most specific to the least specific level
     * @return the base URL without a trailing slash; relative when no specification URL is known
     */
    String resolveOpenApi3BaseUrl(List<?>... serverLists) {
        for (List<?> servers : serverLists) {
            if (!servers.isEmpty()) {
                Map<?, ?> server = NodeUtils.object(servers.get(0));
                String url = Objects.requireNonNullElse(NodeUtils.string(server.get("url")), "/");
                return withoutTrailingSlash(resolve(substituteVariables(url, server)));
            }
        }
        return withoutTrailingSlash(resolve("/"));
    }

    /**
     * Returns the base URL of an OpenAPI 2.0 document. When {@code schemes} lists {@code https}, it is preferred;
     * otherwise its first entry is used. A missing scheme or host is taken from the document URL; without a document
     * URL, the scheme defaults to {@code https} and a missing host leaves a relative URL.
     *
     * @param document the OpenAPI 2.0 document
     * @return the base URL without a trailing slash
     */
    String resolveSwagger2BaseUrl(Map<?, ?> document) {
        String basePath = NodeUtils.nonEmptyString(document.get("basePath"));
        String host = NodeUtils.nonEmptyString(document.get("host"));
        if (host == null && specUrl != null && specUrl.getRawAuthority() != null) {
            host = specUrl.getRawAuthority();
        }
        if (host == null) {
            return withoutTrailingSlash(resolve(Objects.requireNonNullElse(basePath, "/")));
        }
        return withoutTrailingSlash(scheme(NodeUtils.strings(document.get("schemes"))) + "://" + host
                + Objects.requireNonNullElse(basePath, ""));
    }

    /**
     * Resolves a URL against a base URL, as OpenAPI does for relative URLs such as an OAuth2 {@code tokenUrl}.
     *
     * @param base the base URL
     * @param url the URL, absolute or relative
     * @return the absolute URL, or {@code url} unchanged when it is absolute or {@code base} is not absolute
     * @throws UtcpSerializerValidationException when {@code url} is not a valid URI reference
     */
    static String resolveAgainst(String base, String url) {
        if (hasScheme(url) || !hasScheme(base)) {
            return url;
        }
        try {
            return decodeBraces(URI.create(encodeBraces(base)).resolve(encodeBraces(url)).toString());
        } catch (IllegalArgumentException e) {
            throw new UtcpSerializerValidationException("The OpenAPI URL '" + url + "' cannot be resolved against '"
                    + base + "': " + e.getMessage(), e);
        }
    }

    private String scheme(List<String> schemes) {
        if (schemes.contains(HTTPS)) {
            return HTTPS;
        }
        if (!schemes.isEmpty()) {
            return schemes.get(0);
        }
        // The builder accepts only an absolute specification URL, which always has a scheme.
        if (specUrl != null) {
            return specUrl.getScheme();
        }
        return HTTPS;
    }

    private String resolve(String url) {
        if (specUrl == null) {
            return url;
        }
        return resolveAgainst(specUrl.toString(), url);
    }

    private static String substituteVariables(String url, Map<?, ?> server) {
        String result = url;
        for (Map.Entry<?, ?> variable : NodeUtils.object(server.get("variables")).entrySet()) {
            Object defaultValue = NodeUtils.object(variable.getValue()).get("default");
            if (defaultValue != null) {
                result = result.replace("{" + variable.getKey() + "}", String.valueOf(defaultValue));
            }
        }
        return result;
    }

    // Server URLs may keep {variable} templates, which java.net.URI rejects; they are carried through resolution
    // percent-encoded.
    private static String encodeBraces(String url) {
        return url.replace("{", "%7B").replace("}", "%7D");
    }

    private static String decodeBraces(String url) {
        return url.replace("%7B", "{").replace("%7D", "}");
    }

    /**
     * Removes every trailing slash, so that a path template can be appended to the base URL.
     *
     * @param url the URL
     * @return the URL without trailing slashes
     */
    static String withoutTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }

    /**
     * Tells whether a text starts with a URI scheme and a colon: an ASCII letter, then ASCII letters, digits,
     * {@code +}, {@code .}, or {@code -}, then {@code :}. The text after the colon must hold no line terminator.
     */
    private static boolean hasScheme(String text) {
        if (text.isEmpty() || !TextUtils.isAsciiLetter(text.charAt(0))) {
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

    private static boolean isSchemeCharacter(char c) {
        return TextUtils.isAsciiAlphanumeric(c) || c == '+' || c == '.' || c == '-';
    }

    private static boolean hasNoLineTerminator(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            if (isLineTerminator(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Tells whether a character ends a line: LF, CR, NEL, LINE SEPARATOR, or PARAGRAPH SEPARATOR. */
    private static boolean isLineTerminator(char c) {
        return c == '\n' || c == '\r' || c == NEXT_LINE || c == LINE_SEPARATOR || c == PARAGRAPH_SEPARATOR;
    }
}
