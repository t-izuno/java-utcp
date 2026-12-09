package io.nncdevel.utcp.security;

import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * The origin of a URL: scheme, host, and port, with the default port of the scheme filled in.
 *
 * <p>
 * Two URLs have the same origin when all three components are equal, so {@code https://x/} and {@code https://x:443/}
 * share an origin while {@code http://x/} and {@code https://x/} do not.
 *
 * @param scheme the lower-case scheme
 * @param host the lower-case host as it appears in the URL (IPv6 literals keep their brackets)
 * @param port the explicit port, or the default port of the scheme
 */
public record Origin(String scheme, String host, int port) {

    /** The largest TCP port number; {@link TrustBoundary} refuses URLs with a larger port. */
    static final int MAX_PORT = 65_535;

    private static final int HTTP_DEFAULT_PORT = 80;

    private static final int HTTPS_DEFAULT_PORT = 443;

    /** The port {@link URI#getPort()} reports when the URL has none, also used for a scheme without a default port. */
    private static final int UNDEFINED_PORT = -1;

    /** Validates the components. */
    public Origin {
        Objects.requireNonNull(scheme, "scheme");
        Objects.requireNonNull(host, "host");
    }

    /**
     * Returns the origin of a URL.
     *
     * @param uri the URL
     * @return the origin, or empty when the URL has no scheme or host, uses a scheme without a known default port and
     * no explicit port, or has a port outside 0 to 65535
     */
    public static Optional<Origin> of(URI uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            return Optional.empty();
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port == UNDEFINED_PORT) {
            port = defaultPort(lowerScheme);
        }
        if (port < 0 || port > MAX_PORT) {
            return Optional.empty();
        }
        return Optional.of(new Origin(lowerScheme, host.toLowerCase(Locale.ROOT), port));
    }

    /**
     * Tells whether two URLs have the same origin.
     *
     * <p>
     * A URL whose origin cannot be determined never matches, so a malformed redirect target is treated as cross-origin
     * and loses the credentials of the request.
     *
     * @param first one URL
     * @param second the other URL
     * @return {@code true} when both origins are known and equal
     */
    public static boolean isSameOrigin(URI first, URI second) {
        Optional<Origin> origin = of(first);
        return origin.isPresent() && origin.equals(of(second));
    }

    private static int defaultPort(String scheme) {
        return switch (scheme) {
            case "http", "ws" -> HTTP_DEFAULT_PORT;
            case "https", "wss" -> HTTPS_DEFAULT_PORT;
            default -> UNDEFINED_PORT;
        };
    }
}
