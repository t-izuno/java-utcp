package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Determines the base URL of the operations: the {@code servers} of OpenAPI 3.x, or {@code host}, {@code basePath} and
 * {@code schemes} of OpenAPI 2.0. Relative URLs are resolved against the URL the document was read from.
 */
final class ServerUrlConverter {

    private static final Pattern HAS_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:.*");
    private static final String HTTPS = "https";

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
    String openApi3(List<?>... serverLists) {
        for (List<?> servers : serverLists) {
            if (!servers.isEmpty()) {
                Map<?, ?> server = NodeUtils.object(servers.get(0));
                String url = NodeUtils.string(server.get("url"));
                return withoutTrailingSlash(resolve(substituteVariables(url == null ? "/" : url, server)));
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
    String swagger2(Map<?, ?> document) {
        String basePath = NodeUtils.nonEmptyString(document.get("basePath"));
        String path = basePath == null ? "" : basePath;
        String host = NodeUtils.nonEmptyString(document.get("host"));
        if (host == null && specUrl != null && specUrl.getRawAuthority() != null) {
            host = specUrl.getRawAuthority();
        }
        if (host == null) {
            return withoutTrailingSlash(resolve(path.isEmpty() ? "/" : path));
        }
        return withoutTrailingSlash(scheme(NodeUtils.strings(document.get("schemes"))) + "://" + host + path);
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
        if (HAS_SCHEME.matcher(url).matches() || !HAS_SCHEME.matcher(base).matches()) {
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
        return specUrl != null && specUrl.getScheme() != null ? specUrl.getScheme() : HTTPS;
    }

    private String resolve(String url) {
        return specUrl == null ? url : resolveAgainst(specUrl.toString(), url);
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

    private static String withoutTrailingSlash(String url) {
        int end = url.length();
        while (end > 0 && url.charAt(end - 1) == '/') {
            end--;
        }
        return url.substring(0, end);
    }
}
