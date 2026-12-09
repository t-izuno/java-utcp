package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.HeaderValidator;
import io.nncdevel.utcp.security.Origin;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Opens WebSocket connections under the trust boundary of the UTCP specification.
 *
 * <p>
 * The specification requires that every URL a client connects to uses WSS, or plain WS to a literal loopback address,
 * and that on redirects "each hop is re-validated against the same rule, and credentials (auth headers, cookies, query
 * keys, request bodies) are not forwarded across origins" ({@code docs/security.md}, "Client-Enforced Trust Boundary").
 *
 * <p>
 * {@link WebSocket} performs the opening handshake through its {@link HttpClient}, which would follow a redirect of the
 * handshake by itself if the client allowed it, re-sending every header to the new location. The client is therefore
 * built with {@link HttpClient.Redirect#NEVER}: a redirect then fails the handshake with a
 * {@link WebSocketHandshakeException} that carries the response, and this class follows the {@code Location} itself, up
 * to {@link #MAX_REDIRECTS} hops. For every hop it
 *
 * <ul>
 * <li>maps {@code http} and {@code https} targets to {@code ws} and {@code wss} (RFC 6455, section 3) and validates the
 * target with {@link TrustBoundary#requireAllowedUrl(URI, Transport, String)};
 * <li>refuses to move from a non-loopback origin into loopback, the rule {@code docs/protocols/http.md} states for HTTP
 * redirects;
 * <li>once the origin has changed, removes every handshake header outside {@code Accept}, {@code Accept-Language},
 * {@code User-Agent}, {@code Cache-Control}, and {@code Pragma}, and the query parameters that carry credentials, for
 * the rest of the chain. The subprotocol is kept because it carries no credential.
 * </ul>
 *
 * <p>
 * Instances are thread-safe.
 */
final class WebSocketConnector {

    /** The number of handshake redirects followed before the connection fails. */
    static final int MAX_REDIRECTS = 10;

    private static final Set<String> CROSS_ORIGIN_HEADERS = Set.of("accept", "accept-language", "user-agent",
            "cache-control", "pragma");

    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);

    private final HttpClient httpClient;

    /**
     * Creates a connector.
     *
     * @param httpClient the client of the handshakes; must not follow redirects
     * @throws IllegalArgumentException if the client follows redirects
     */
    WebSocketConnector(HttpClient httpClient) {
        if (httpClient.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("The HttpClient must be built with HttpClient.Redirect.NEVER");
        }
        this.httpClient = httpClient;
    }

    /**
     * Opens a connection, following redirects of the handshake under the trust boundary.
     *
     * @param request the handshake
     * @param timeout the timeout of each handshake
     * @param context what the connection is for, such as {@code manual discovery}; included in error messages
     * @return the open session; its {@link WebSocketSession#uri()} is the URL after redirects
     * @throws UtcpSecurityException if a URL or header is not allowed, a redirect leads into loopback from a remote
     *     origin, or the redirect limit is exceeded
     * @throws UtcpException if the handshake fails or times out
     * @throws InterruptedException if the thread is interrupted
     */
    WebSocketSession connect(HandshakeRequest request, Duration timeout, String context) throws InterruptedException {
        URI current = TrustBoundary.requireAllowedUrl(request.uri(), Transport.WEBSOCKET, context);
        request.headers().forEach(HeaderValidator::requireValid);
        Map<String, String> headers = request.headers();
        boolean crossedOrigin = false;
        for (int redirects = 0;; redirects++) {
            WebSocketSession session = new WebSocketSession();
            Optional<HttpResponse<?>> rejection = handshake(current, headers, request, session, timeout, context);
            if (rejection.isEmpty()) {
                return session;
            }
            HttpResponse<?> response = rejection.get();
            Optional<String> location = response.headers().firstValue("Location");
            if (!REDIRECT_STATUSES.contains(response.statusCode()) || location.isEmpty()) {
                throw new UtcpException("WebSocket handshake for " + context + " to " + TrustBoundary.redact(current)
                        + " failed with status " + response.statusCode());
            }
            if (redirects >= MAX_REDIRECTS) {
                throw new UtcpSecurityException("Too many redirects for " + context + " (limit " + MAX_REDIRECTS
                        + ")");
            }
            URI target = redirectTarget(current, location.get(), context);
            crossedOrigin = crossedOrigin || !Origin.isSameOrigin(current, target);
            if (crossedOrigin) {
                headers = withoutCredentialHeaders(headers, request.credentials());
                target = withoutQueryParameters(target, request.credentials().queryParameterNames());
            }
            current = target;
        }
    }

    /**
     * Resolves and validates the target of a handshake redirect.
     *
     * @param current the URL that answered with the redirect
     * @param location the {@code Location} header
     * @param context what the connection is for; included in error messages
     * @return the target as a {@code ws} or {@code wss} URL
     * @throws UtcpSecurityException if the location cannot be parsed, the target is not allowed, or the redirect leads
     *     from a non-loopback origin into loopback
     */
    static URI redirectTarget(URI current, String location, String context) {
        URI target;
        try {
            target = toWebSocketScheme(current.resolve(new URI(location.strip())));
        } catch (URISyntaxException e) {
            throw new UtcpSecurityException("Invalid redirect location for " + context + ": " + e.getReason());
        }
        TrustBoundary.requireAllowedUrl(target, Transport.WEBSOCKET, "redirect target of " + context);
        if (!TrustBoundary.isLoopback(current) && TrustBoundary.isLoopback(target)) {
            throw new UtcpSecurityException("Redirect for " + context + " from the non-loopback origin "
                    + TrustBoundary.redact(current) + " is never followed into loopback: "
                    + TrustBoundary.redact(target));
        }
        return target;
    }

    /**
     * Performs one opening handshake.
     *
     * @return empty when the connection is open, otherwise the response that rejected the handshake
     */
    private Optional<HttpResponse<?>> handshake(URI uri, Map<String, String> headers, HandshakeRequest request,
            WebSocketSession session, Duration timeout, String context) throws InterruptedException {
        WebSocket.Builder builder = httpClient.newWebSocketBuilder().connectTimeout(timeout);
        headers.forEach(builder::header);
        String subprotocol = request.subprotocol();
        if (subprotocol != null) {
            builder.subprotocols(subprotocol);
        }
        CompletableFuture<WebSocket> future = builder.buildAsync(uri, session);
        try {
            session.opened(future.get(timeout.toMillis(), TimeUnit.MILLISECONDS), uri);
            return Optional.empty();
        } catch (ExecutionException e) {
            Throwable cause = Objects.requireNonNullElse(e.getCause(), e);
            if (cause instanceof WebSocketHandshakeException rejected) {
                return Optional.of(rejected.getResponse());
            }
            if (cause instanceof IllegalArgumentException) {
                // The JDK refuses headers it manages itself (Sec-WebSocket-*, Host, Connection, Upgrade, ...) and
                // malformed subprotocols by failing the future.
                throw new UtcpException("Invalid WebSocket handshake for " + context + ": " + cause.getMessage(),
                        cause);
            }
            throw new UtcpException("Could not open the WebSocket connection for " + context + " to "
                    + TrustBoundary.redact(uri), cause);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new UtcpException("WebSocket handshake for " + context + " to " + TrustBoundary.redact(uri)
                    + " timed out after " + timeout.toSeconds() + " s", e);
        }
    }

    private static URI toWebSocketScheme(URI uri) throws URISyntaxException {
        String scheme = uri.getScheme();
        if (scheme == null) {
            return uri;
        }
        String mapped = switch (scheme.toLowerCase(Locale.ROOT)) {
            case "http" -> "ws";
            case "https" -> "wss";
            default -> scheme;
        };
        if (mapped.equals(scheme)) {
            return uri;
        }
        return new URI(mapped + uri.toString().substring(scheme.length()));
    }

    private static Map<String, String> withoutCredentialHeaders(Map<String, String> headers,
            CredentialLocations credentials) {
        Map<String, String> kept = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (CROSS_ORIGIN_HEADERS.contains(lower) && !credentials.isCredentialHeader(lower)) {
                kept.put(name, value);
            }
        });
        return kept;
    }

    private static URI withoutQueryParameters(URI uri, Set<String> names) {
        String query = uri.getRawQuery();
        if (query == null || names.isEmpty()) {
            return uri;
        }
        StringJoiner kept = new StringJoiner("&");
        for (String pair : queryPairs(query)) {
            String rawName = parameterName(pair);
            // A java.net.URI only holds well-formed percent escapes, so decoding its raw query cannot fail.
            if (!names.contains(URLDecoder.decode(rawName, StandardCharsets.UTF_8))) {
                kept.add(pair);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(uri.getScheme()).append("://").append(uri.getRawAuthority());
        if (uri.getRawPath() != null) {
            sb.append(uri.getRawPath());
        }
        if (kept.length() > 0) {
            sb.append('?').append(kept);
        }
        return URI.create(sb.toString());
    }

    /**
     * Splits a raw query at every {@code &}, keeping empty pairs, including leading and trailing ones.
     *
     * @param query the raw query
     * @return the pairs in order; one empty pair for an empty query
     */
    static List<String> queryPairs(String query) {
        List<String> pairs = new ArrayList<>();
        int from = 0;
        int amp = query.indexOf('&');
        while (amp >= 0) {
            pairs.add(query.substring(from, amp));
            from = amp + 1;
            amp = query.indexOf('&', from);
        }
        pairs.add(query.substring(from));
        return pairs;
    }

    /**
     * Returns the raw name of a query pair: the text before its first {@code =}, or the whole pair without one.
     *
     * @param pair the raw pair
     * @return the raw name
     */
    static String parameterName(String pair) {
        int equals = pair.indexOf('=');
        if (equals < 0) {
            return pair;
        }
        return pair.substring(0, equals);
    }
}
