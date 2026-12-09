package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.HeaderValidator;
import io.nncdevel.utcp.security.Origin;
import io.nncdevel.utcp.security.RedirectRules;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * to {@link RedirectRules#MAX_REDIRECTS} hops. For every hop it
 *
 * <ul>
 * <li>maps {@code http} and {@code https} targets to {@code ws} and {@code wss} and drops the fragment (RFC 6455,
 * section 3), then checks the target with {@link RedirectRules#requireAllowedTarget}, which also refuses to move from a
 * non-loopback origin into loopback;
 * <li>once the origin has changed, keeps only the headers {@link RedirectRules#isKeptAcrossOrigins} allows and removes
 * the query parameters that carry credentials, for the rest of the chain. The subprotocol is kept because it carries no
 * credential.
 * </ul>
 *
 * <p>
 * A handshake that the server rejects with a status other than a followed redirect fails with
 * {@link HandshakeRejectedException}, which carries the status.
 *
 * <p>
 * Instances are thread-safe.
 */
final class WebSocketConnector {

    /**
     * How much longer than the handshake timeout given to the JDK this class waits for the handshake. With equal
     * timeouts, whichever timer fired first decided the error message; the margin lets the JDK report the timeout, and
     * the wait only guards against a handshake the JDK never completes.
     */
    private static final Duration HANDSHAKE_WAIT_MARGIN = Duration.ofSeconds(1);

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
     * @throws HandshakeRejectedException if the server answers the handshake with a status that is not a redirect, or
     *     with a redirect without {@code Location}
     * @throws UtcpException if the handshake fails or times out
     * @throws InterruptedException if the thread is interrupted; the pending handshake is cancelled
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
            if (!RedirectRules.isRedirectStatus(response.statusCode()) || location.isEmpty()) {
                throw new HandshakeRejectedException(response.statusCode(), "WebSocket handshake for " + context
                        + " to " + TrustBoundary.redact(current) + " failed with status " + response.statusCode());
            }
            if (redirects >= RedirectRules.MAX_REDIRECTS) {
                throw new UtcpSecurityException("Too many redirects for " + context + " (limit "
                        + RedirectRules.MAX_REDIRECTS + ")");
            }
            URI target = redirectTarget(current, location.get(), context);
            crossedOrigin = crossedOrigin || !Origin.isSameOrigin(current, target);
            if (crossedOrigin) {
                headers = withoutCredentialHeaders(headers, request.credentials());
                target = RedirectRules.withoutCredentialQuery(target, request.credentials());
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
        URI target = webSocketUrl(RedirectRules.resolveLocation(current, location, context));
        return RedirectRules.requireAllowedTarget(current, target, Transport.WEBSOCKET, context);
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
            session.opened(future.get(timeout.plus(HANDSHAKE_WAIT_MARGIN).toMillis(), TimeUnit.MILLISECONDS), uri);
            return Optional.empty();
        } catch (InterruptedException e) {
            session.abandon();
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = Objects.requireNonNullElse(e.getCause(), e);
            if (cause instanceof WebSocketHandshakeException rejected) {
                return Optional.of(rejected.getResponse());
            }
            if (cause instanceof HttpTimeoutException) {
                throw timedOut(uri, timeout, context, cause);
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
            session.abandon();
            future.cancel(true);
            throw timedOut(uri, timeout, context, e);
        }
    }

    private static UtcpException timedOut(URI uri, Duration timeout, String context, Throwable cause) {
        return new UtcpException("WebSocket handshake for " + context + " to " + TrustBoundary.redact(uri)
                + " timed out after " + timeout.toSeconds() + " s", cause);
    }

    /**
     * Maps an {@code http} or {@code https} redirect target, which is absolute after resolving, to {@code ws} or
     * {@code wss} and drops its fragment. The URL is rebuilt from its raw parts; the multi-argument {@link URI}
     * constructors would quote the {@code %} of existing escapes again.
     */
    private static URI webSocketUrl(URI uri) {
        String scheme = uri.getScheme();
        String mapped = switch (scheme.toLowerCase(Locale.ROOT)) {
            case "http" -> "ws";
            case "https" -> "wss";
            default -> scheme;
        };
        return URI.create(mapped + ":" + uri.getRawSchemeSpecificPart());
    }

    private static Map<String, String> withoutCredentialHeaders(Map<String, String> headers,
            CredentialLocations credentials) {
        Map<String, String> kept = new LinkedHashMap<>();
        headers.forEach((name, value) -> {
            if (RedirectRules.isKeptAcrossOrigins(name, credentials)) {
                kept.put(name, value);
            }
        });
        return kept;
    }
}
