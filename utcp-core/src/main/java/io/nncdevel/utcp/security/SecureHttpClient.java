package io.nncdevel.utcp.security;

import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import io.nncdevel.utcp.spi.HttpClientFactory;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Sends HTTP requests under the trust boundary of the UTCP specification, following redirects one hop at a time.
 *
 * <p>
 * The underlying {@link HttpClient} must be built with {@link HttpClient.Redirect#NEVER}; this class follows
 * {@code 301}, {@code 302}, {@code 303}, {@code 307}, and {@code 308} itself, up to a limit, and for every hop:
 *
 * <ul>
 * <li>validates the target with {@link TrustBoundary#requireAllowedUrl(URI, Transport, String)};
 * <li>refuses to move from a non-loopback origin into loopback ({@code docs/protocols/http.md}: "A redirect is never
 * followed from a non-loopback origin into loopback");
 * <li>once the origin (scheme, host, port) has changed, removes credentials for the rest of the chain: every header
 * outside {@code Accept}, {@code Accept-Language}, {@code User-Agent}, {@code Cache-Control}, and {@code Pragma} (so
 * {@code Authorization}, {@code Proxy-Authorization}, {@code Cookie}, and API key headers are gone), the headers and
 * query parameters named by {@link CredentialLocations}, and the request body;
 * <li>switches to {@code GET} without a body on {@code 303}, and on {@code 301} or {@code 302} after a {@code POST};
 * {@code 307} and {@code 308} keep the method, and keep the body only within the same origin.
 * </ul>
 *
 * <p>
 * Headers are removed by an allowlist rather than by recognizing credential names, because a credential header can have
 * any name. The response returned by {@link #send} is the final one; its {@link HttpResponse#uri()} is the final URL,
 * which decides the local-development exemption of {@link TrustBoundary#requireNoLoopbackDeclarations}.
 *
 * <p>
 * Instances are thread-safe when the underlying client is.
 */
public final class SecureHttpClient {

    /** The redirect limit used by {@link #SecureHttpClient(HttpClient)}. */
    public static final int DEFAULT_MAX_REDIRECTS = 10;

    private static final Set<String> CROSS_ORIGIN_HEADERS = Set.of("accept", "accept-language", "user-agent",
            "cache-control", "pragma");

    private static final int MOVED_PERMANENTLY = 301;

    private static final int FOUND = 302;

    private static final int SEE_OTHER = 303;

    private static final int TEMPORARY_REDIRECT = 307;

    private static final int PERMANENT_REDIRECT = 308;

    private static final Set<Integer> REDIRECT_STATUSES = Set.of(MOVED_PERMANENTLY, FOUND, SEE_OTHER,
            TEMPORARY_REDIRECT, PERMANENT_REDIRECT);

    private final HttpClient client;

    private final int maxRedirects;

    /**
     * Creates a client from the user's network settings, with {@link #DEFAULT_MAX_REDIRECTS}.
     *
     * <p>
     * The builder from {@code factory} keeps its proxy selector, authenticator, and connect timeout; only automatic
     * redirects are turned off, because this class follows them itself.
     *
     * @param factory the factory of the registry, which supplies the proxy and timeout settings
     * @return the client
     */
    public static SecureHttpClient create(HttpClientFactory factory) {
        return new SecureHttpClient(factory.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build());
    }

    /**
     * Creates a client with {@link #DEFAULT_MAX_REDIRECTS}.
     *
     * @param client the client; must not follow redirects itself
     * @throws IllegalArgumentException if the client follows redirects
     */
    public SecureHttpClient(HttpClient client) {
        this(client, DEFAULT_MAX_REDIRECTS);
    }

    /**
     * Creates a client.
     *
     * @param client the client; must not follow redirects itself
     * @param maxRedirects the number of redirects followed before the request fails; zero refuses every redirect
     * @throws IllegalArgumentException if the client follows redirects or the limit is negative
     */
    public SecureHttpClient(HttpClient client, int maxRedirects) {
        Objects.requireNonNull(client, "client");
        if (client.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("The HttpClient must be built with HttpClient.Redirect.NEVER so that"
                    + " every redirect hop is validated");
        }
        if (maxRedirects < 0) {
            throw new IllegalArgumentException("maxRedirects must not be negative: " + maxRedirects);
        }
        this.client = client;
        this.maxRedirects = maxRedirects;
    }

    /**
     * Sends a request and follows redirects under the trust boundary.
     *
     * <p>
     * Bodies of redirect responses are discarded; {@code handler} is applied to the final response only.
     *
     * @param <T> the body type
     * @param request the request; its URL is validated before anything is sent
     * @param handler the body handler for the final response
     * @param credentials credential locations that are not recognizable by name, such as an API key query parameter
     * @param context what the request is for, such as {@code tool invocation}; included in error messages
     * @return the final response
     * @throws UtcpSecurityException if a URL is not allowed, a redirect leads into loopback from a remote origin, a
     *     {@code Location} header cannot be parsed, or the redirect limit is exceeded
     * @throws IOException if sending or receiving fails
     * @throws InterruptedException if the thread is interrupted
     */
    public <T> HttpResponse<T> send(HttpRequest request, BodyHandler<T> handler, CredentialLocations credentials,
            String context) throws IOException, InterruptedException {
        URI current = TrustBoundary.requireAllowedUrl(request.uri(), Transport.HTTP, context);
        HttpRequest hop = request;
        boolean crossedOrigin = false;
        for (int redirects = 0;; redirects++) {
            HttpResponse<T> response = client.send(hop, discardingRedirects(handler));
            if (!isRedirectToFollow(response.statusCode(), response.headers())) {
                return response;
            }
            if (redirects >= maxRedirects) {
                throw new UtcpSecurityException("Too many redirects for " + context + " (limit " + maxRedirects
                        + ")");
            }
            URI target = resolveLocation(current, location(response.headers()), context);
            TrustBoundary.requireAllowedUrl(target, Transport.HTTP, "redirect target of " + context);
            if (!TrustBoundary.isLoopback(current) && TrustBoundary.isLoopback(target)) {
                throw new UtcpSecurityException("Redirect for " + context + " from the non-loopback origin "
                        + TrustBoundary.redact(current) + " is never followed into loopback: "
                        + TrustBoundary.redact(target));
            }
            crossedOrigin = crossedOrigin || !Origin.isSameOrigin(current, target);
            if (crossedOrigin) {
                target = removeQueryParameters(target, credentials.queryParameterNames());
            }
            hop = nextRequest(hop, response.statusCode(), target, crossedOrigin, credentials);
            current = target;
        }
    }

    /**
     * Sends a request that must not be redirected, such as an OAuth2 token request.
     *
     * <p>
     * The specification requires that redirects from the token endpoint are refused ({@code docs/security.md}, MCP), so
     * a redirect status with a {@code Location} header fails instead of being followed.
     *
     * @param <T> the body type
     * @param request the request; its URL is validated before anything is sent
     * @param handler the body handler for the response
     * @param context what the request is for, such as {@code OAuth2 token request}; included in error messages
     * @return the response
     * @throws UtcpSecurityException if the URL is not allowed or the server answers with a redirect
     * @throws IOException if sending or receiving fails
     * @throws InterruptedException if the thread is interrupted
     */
    public <T> HttpResponse<T> sendWithoutRedirect(HttpRequest request, BodyHandler<T> handler, String context)
            throws IOException, InterruptedException {
        TrustBoundary.requireAllowedUrl(request.uri(), Transport.HTTP, context);
        HttpResponse<T> response = client.send(request, discardingRedirects(handler));
        if (isRedirectToFollow(response.statusCode(), response.headers())) {
            throw new UtcpSecurityException("Redirects are refused for " + context + " (status "
                    + response.statusCode() + " from " + TrustBoundary.redact(request.uri()) + ")");
        }
        return response;
    }

    /**
     * Applies the caller's handler to the final response only. A redirect body is replaced by {@code null}, which is
     * never returned: handing it to the caller's handler instead would, for streaming handlers such as
     * {@code ofInputStream}, open a stream nobody closes.
     */
    private static <T> BodyHandler<T> discardingRedirects(BodyHandler<T> handler) {
        return info -> isRedirectToFollow(info.statusCode(), info.headers())
                ? BodySubscribers.replacing(null)
                : handler.apply(info);
    }

    private static boolean isRedirectToFollow(int status, HttpHeaders headers) {
        return REDIRECT_STATUSES.contains(status) && headers.firstValue("Location").isPresent();
    }

    private static String location(HttpHeaders headers) {
        return headers.firstValue("Location").orElseThrow();
    }

    private static URI resolveLocation(URI current, String location, String context) {
        try {
            return current.resolve(new URI(location.strip()));
        } catch (URISyntaxException e) {
            throw new UtcpSecurityException("Invalid redirect location for " + context + ": " + e.getReason());
        }
    }

    private static HttpRequest nextRequest(HttpRequest previous, int status, URI target, boolean crossedOrigin,
            CredentialLocations credentials) {
        String method = previous.method();
        boolean toGet = (status == SEE_OTHER && !method.equals("HEAD"))
                || ((status == MOVED_PERMANENTLY || status == FOUND) && method.equals("POST"));
        boolean dropBody = toGet || crossedOrigin;
        HttpRequest.Builder builder = HttpRequest.newBuilder(previous,
                (name, value) -> keepHeader(name, crossedOrigin, dropBody, credentials)).uri(target);
        if (toGet) {
            return builder.GET().build();
        }
        Optional<HttpRequest.BodyPublisher> body = previous.bodyPublisher();
        HttpRequest.BodyPublisher publisher = dropBody || body.isEmpty()
                ? HttpRequest.BodyPublishers.noBody()
                : body.get();
        return builder.method(method, publisher).build();
    }

    private static boolean keepHeader(String name, boolean crossedOrigin, boolean dropBody,
            CredentialLocations credentials) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (crossedOrigin) {
            return CROSS_ORIGIN_HEADERS.contains(lower) && !credentials.isCredentialHeader(lower);
        }
        return !(dropBody && lower.startsWith("content-"));
    }

    private static URI removeQueryParameters(URI uri, Set<String> names) {
        String query = uri.getRawQuery();
        if (query == null || names.isEmpty()) {
            return uri;
        }
        StringJoiner kept = new StringJoiner("&");
        for (String pair : query.split("&", -1)) {
            int equals = pair.indexOf('=');
            String rawName = equals < 0 ? pair : pair.substring(0, equals);
            if (!isCredentialParameter(rawName, names)) {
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
        if (uri.getRawFragment() != null) {
            sb.append('#').append(uri.getRawFragment());
        }
        return URI.create(sb.toString());
    }

    private static boolean isCredentialParameter(String rawName, Set<String> names) {
        // A java.net.URI only holds well-formed percent escapes, so decoding its raw query cannot fail.
        return names.contains(URLDecoder.decode(rawName, StandardCharsets.UTF_8));
    }
}
