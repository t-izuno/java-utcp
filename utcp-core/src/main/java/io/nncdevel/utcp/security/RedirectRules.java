package io.nncdevel.utcp.security;

import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;

/**
 * The redirect rules of the trust boundary that every client following redirects itself applies, whether it sends HTTP
 * requests ({@link SecureHttpClient}) or WebSocket opening handshakes.
 *
 * <p>
 * The specification requires that on redirects "each hop is re-validated against the same rule, and credentials (auth
 * headers, cookies, query keys, request bodies) are not forwarded across origins" ({@code docs/security.md},
 * "Client-Enforced Trust Boundary"), and that "a redirect is never followed from a non-loopback origin into loopback"
 * ({@code docs/protocols/http.md}). Keeping the rules in one class means a protocol cannot loosen them alone.
 *
 * <p>
 * Once a redirect has changed the origin, only the headers {@code Accept}, {@code Accept-Language}, {@code User-Agent},
 * {@code Cache-Control}, and {@code Pragma} are kept, and not even those when {@link CredentialLocations} names them.
 * Headers are kept by an allowlist rather than removed by recognizing credential names, because a credential header can
 * have any name.
 */
public final class RedirectRules {

    /** The number of redirects a client follows before the request fails. */
    public static final int MAX_REDIRECTS = 10;

    private static final Set<String> CROSS_ORIGIN_HEADERS = Set.of("accept", "accept-language", "user-agent",
            "cache-control", "pragma");

    private static final int MOVED_PERMANENTLY = 301;

    private static final int FOUND = 302;

    private static final int SEE_OTHER = 303;

    private static final int TEMPORARY_REDIRECT = 307;

    private static final int PERMANENT_REDIRECT = 308;

    private static final Set<Integer> REDIRECT_STATUSES = Set.of(MOVED_PERMANENTLY, FOUND, SEE_OTHER,
            TEMPORARY_REDIRECT, PERMANENT_REDIRECT);

    private RedirectRules() {
    }

    /**
     * Tests if a status code asks the client to follow its {@code Location} header.
     *
     * @param status the HTTP status code
     * @return {@code true} for {@code 301}, {@code 302}, {@code 303}, {@code 307}, and {@code 308}
     */
    public static boolean isRedirectStatus(int status) {
        return REDIRECT_STATUSES.contains(status);
    }

    /**
     * Resolves the {@code Location} header of a redirect against the URL that answered with it.
     *
     * @param current the URL that answered with the redirect
     * @param location the value of the {@code Location} header; surrounding whitespace is ignored
     * @param context what the request is for, such as {@code tool invocation}; included in the error message
     * @return the absolute target, not yet validated
     * @throws UtcpSecurityException if the location cannot be parsed
     */
    public static URI resolveLocation(URI current, String location, String context) {
        try {
            return current.resolve(new URI(location.strip()));
        } catch (URISyntaxException e) {
            throw new UtcpSecurityException("Invalid redirect location for " + context + ": " + e.getReason());
        }
    }

    /**
     * Checks the target of a redirect: it must pass the destination rule of the transport, and a redirect from a
     * non-loopback origin may not lead into loopback.
     *
     * @param current the URL that answered with the redirect
     * @param target the resolved target
     * @param transport the scheme family the client connects with
     * @param context what the request is for; included in error messages
     * @return the same target
     * @throws UtcpSecurityException if the target is not allowed or leads from a non-loopback origin into loopback
     */
    public static URI requireAllowedTarget(URI current, URI target, Transport transport, String context) {
        TrustBoundary.requireAllowedUrl(target, transport, "redirect target of " + context);
        if (!TrustBoundary.isLoopback(current) && TrustBoundary.isLoopback(target)) {
            throw new UtcpSecurityException("Redirect for " + context + " from the non-loopback origin "
                    + TrustBoundary.redact(current) + " is never followed into loopback: "
                    + TrustBoundary.redact(target));
        }
        return target;
    }

    /**
     * Tests if a header is sent again after a redirect has changed the origin.
     *
     * @param name the header name, in any case
     * @param credentials the credential locations of the request
     * @return {@code true} if the header is on the cross-origin allowlist and {@code credentials} does not name it
     */
    public static boolean isKeptAcrossOrigins(String name, CredentialLocations credentials) {
        String lower = name.toLowerCase(Locale.ROOT);
        return CROSS_ORIGIN_HEADERS.contains(lower) && !credentials.isCredentialHeader(lower);
    }

    /**
     * Removes the query parameters that carry credentials from a URL, for a redirect that has changed the origin.
     *
     * <p>
     * Parameter names are compared after percent-decoding. Other parameters keep their order and encoding, and the
     * fragment is kept.
     *
     * @param uri the redirect target, an absolute URL with an authority
     * @param credentials the credential locations of the request
     * @return the URL without the parameters named by {@link CredentialLocations#queryParameterNames()}; the same URL
     * when it has no query or no names are given
     * @throws IllegalArgumentException if the URL is relative or has no authority
     */
    public static URI withoutCredentialQuery(URI uri, CredentialLocations credentials) {
        if (uri.getScheme() == null || uri.getRawAuthority() == null) {
            throw new IllegalArgumentException("Not an absolute URL with an authority: " + TrustBoundary.redact(uri));
        }
        Set<String> names = credentials.queryParameterNames();
        String query = uri.getRawQuery();
        if (query == null || names.isEmpty()) {
            return uri;
        }
        StringJoiner kept = new StringJoiner("&");
        for (String pair : TrustBoundary.splitKeepingEmptyParts(query, '&')) {
            if (!isCredentialParameter(TrustBoundary.textBefore(pair, '='), names)) {
                kept.add(pair);
            }
        }
        StringBuilder sb = new StringBuilder();
        // A URI with a query is hierarchical, and a hierarchical URI has a path, empty when absent.
        sb.append(uri.getScheme()).append("://").append(uri.getRawAuthority()).append(uri.getRawPath());
        if (kept.length() > 0) {
            sb.append('?').append(kept);
        }
        if (uri.getRawFragment() != null) {
            sb.append('#').append(uri.getRawFragment());
        }
        return URI.create(sb.toString());
    }

    /**
     * Tests if a redirect status changes the request to {@code GET} without a body: {@code 303} for every method but
     * {@code HEAD}, and {@code 301} or {@code 302} after a {@code POST}.
     *
     * @param status the redirect status
     * @param method the method of the request that was redirected
     * @return {@code true} if the next request is a {@code GET}
     */
    static boolean switchesToGet(int status, String method) {
        return (status == SEE_OTHER && !method.equals("HEAD"))
                || ((status == MOVED_PERMANENTLY || status == FOUND) && method.equals("POST"));
    }

    private static boolean isCredentialParameter(String rawName, Set<String> names) {
        // A java.net.URI only holds well-formed percent escapes, so decoding its raw query cannot fail.
        return names.contains(URLDecoder.decode(rawName, StandardCharsets.UTF_8));
    }
}
