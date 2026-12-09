package io.nncdevel.utcp.security;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/**
 * Fetches and caches OAuth2 access tokens with the client credentials grant (RFC 6749, section 4.4).
 *
 * <p>
 * The behavior follows the UTCP specification:
 *
 * <ul>
 * <li>the token URL is validated by the destination rule before any credential is sent, and redirects from the token
 * endpoint are refused ({@code docs/security.md}, "Client-Enforced Trust Boundary");
 * <li>the returned {@code access_token} must be a non-empty string of visible ASCII characters;
 * <li>tokens are cached per full credential configuration (token URL, client id, client secret, and scope), so two
 * configurations that share only a client id never receive each other's tokens ({@code docs/protocols/http.md}, "OAuth2
 * Token Caching"); concurrent first requests for one configuration share a single fetch.
 * </ul>
 *
 * <p>
 * The cache holds a digest of the client secret, not the secret itself, and keeps a configuration only while it has a
 * usable token: an entry is removed when its fetch fails, its token is not cacheable, or it is invalidated, and entries
 * with an expired token are removed when the cache is full. At most {@value #MAX_CACHED_CONFIGURATIONS} configurations
 * are cached; beyond that, tokens of further configurations are fetched on every call. A response body longer than
 * {@value #MAX_RESPONSE_SIZE} bytes fails the request; the body is read only up to that limit and then closed, so a
 * server cannot make the client buffer an unbounded body.
 *
 * <p>
 * The client authenticates with HTTP Basic first, because RFC 6749, section 2.3.1 requires authorization servers to
 * support it and discourages credentials in the request body. When the server answers {@code 400} or {@code 401}, the
 * request is repeated once with the credentials in the body; the HTTP protocol page lists both methods.
 *
 * <p>
 * A token is reused until {@code expires_in} seconds have passed, less a safety margin of 30 seconds (at most half the
 * lifetime). A response without {@code expires_in} is cached until {@link #invalidate} is called, for example after the
 * resource server rejected the token. A non-positive {@code expires_in} is returned once and not cached.
 *
 * <p>
 * Instances are thread-safe.
 */
public final class OAuth2TokenClient {

    /** The token request timeout used by {@link #OAuth2TokenClient(SecureHttpClient, JsonCodec)}. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    /**
     * The largest token response body, success or error, in bytes. A token response is a small JSON object, and the
     * access token travels in an {@code Authorization} header, which servers commonly limit to a few KiB; 64 KiB leaves
     * room for large JWTs while keeping each response far below the 16 MiB limit of tool responses.
     */
    static final int MAX_RESPONSE_SIZE = 64 * 1024;

    /** The number of credential configurations whose tokens are cached. */
    static final int MAX_CACHED_CONFIGURATIONS = 256;

    private static final String CONTEXT = "OAuth2 token request";

    private static final int BAD_REQUEST = 400;

    private static final int UNAUTHORIZED = 401;

    private static final int SUCCESS_CLASS = 2;

    private static final int STATUS_CLASS_DIVISOR = 100;

    private static final char FIRST_VISIBLE_ASCII = 0x21;

    private static final char LAST_VISIBLE_ASCII = 0x7e;

    /** Longer {@code error} codes are not echoed into exception messages. */
    private static final int MAX_ERROR_CODE_LENGTH = 64;

    private static final long MAX_LIFETIME_SECONDS = Integer.MAX_VALUE;
    private static final int MAX_INTEGER_DIGITS = 18;

    private static final Duration MAX_REFRESH_MARGIN = Duration.ofSeconds(30);

    /** The refresh margin is at most the lifetime divided by this, so that a short-lived token is still reused. */
    private static final int REFRESH_MARGIN_LIFETIME_DIVISOR = 2;

    private final SecureHttpClient httpClient;

    private final JsonCodec codec;

    private final Clock clock;

    private final Duration timeout;

    @SharedMutableState(reason = "Tokens per credential configuration, shared by every call through this instance on "
            + "purpose: protocols are shared instances and the specification asks for tokens to be reused. The key is "
            + "the full configuration, so configurations never see each other's tokens; each slot guards its token "
            + "with its own lock, and a slot is used only while it is still the one mapped to its key.")
    private final ConcurrentHashMap<CacheKey, Slot> cache = new ConcurrentHashMap<>();

    @SharedMutableState(reason = "Serializes adding slots, so that the size check and the insertion are one step and the "
            + "cache never holds more than MAX_CACHED_CONFIGURATIONS slots. Removals do not take it: they only shrink "
            + "the cache.")
    private final ReentrantLock insertion = new ReentrantLock();

    /**
     * Creates a client with the system clock and {@link #DEFAULT_TIMEOUT}.
     *
     * @param httpClient the client that sends token requests under the trust boundary
     * @param codec the codec that parses token responses
     */
    public OAuth2TokenClient(SecureHttpClient httpClient, JsonCodec codec) {
        this(httpClient, codec, Clock.systemUTC(), DEFAULT_TIMEOUT);
    }

    /**
     * Creates a client.
     *
     * @param httpClient the client that sends token requests under the trust boundary
     * @param codec the codec that parses token responses
     * @param clock the clock that decides token expiry
     * @param timeout the timeout of each token request
     */
    public OAuth2TokenClient(SecureHttpClient httpClient, JsonCodec codec, Clock clock, Duration timeout) {
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    /**
     * Returns an access token for a configuration, from the cache when it is still valid.
     *
     * @param auth the configuration, with variables already substituted
     * @return the access token
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the token URL is not allowed or the token endpoint
     *     redirects
     * @throws UtcpException if the token endpoint fails or returns an invalid response
     * @throws IOException if sending or receiving fails
     * @throws InterruptedException if the thread is interrupted
     */
    public String accessToken(OAuth2Auth auth) throws IOException, InterruptedException {
        CacheKey key = CacheKey.of(auth);
        String token = null;
        while (token == null) {
            token = accessToken(auth, key, slotFor(key));
        }
        return token;
    }

    /**
     * Returns the token of a slot, fetching it when the slot has no valid one, or {@code null} when the slot was
     * removed while this thread waited for its lock; the caller then retries with the slot now mapped to the key, so
     * that concurrent requests still share one fetch.
     */
    private @Nullable String accessToken(OAuth2Auth auth, CacheKey key, Slot slot) throws IOException,
            InterruptedException {
        slot.lock.lock();
        try {
            if (slot.shared && cache.get(key) != slot) {
                return null;
            }
            String valid = slot.validTokenAt(clock.instant());
            if (valid != null) {
                return valid;
            }
            slot.token = null;
            boolean kept = false;
            try {
                CachedToken fetched = fetch(auth);
                if (fetched.isValidAt(clock.instant())) {
                    slot.token = fetched;
                    kept = true;
                }
                return fetched.value();
            } finally {
                if (!kept) {
                    cache.remove(key, slot);
                }
            }
        } finally {
            slot.lock.unlock();
        }
    }

    /**
     * Returns the slot mapped to a key, adding one when there is room. When the cache is full after removing the slots
     * without a valid token, an unshared slot is returned, so the token is fetched without being cached: evicting a
     * valid token of another configuration would only move the extra fetch there.
     */
    private Slot slotFor(CacheKey key) {
        Slot existing = cache.get(key);
        if (existing != null) {
            return existing;
        }
        insertion.lock();
        try {
            existing = cache.get(key);
            if (existing != null) {
                return existing;
            }
            if (cache.size() >= MAX_CACHED_CONFIGURATIONS) {
                removeSlotsWithoutValidToken();
            }
            if (cache.size() >= MAX_CACHED_CONFIGURATIONS) {
                return new Slot(false);
            }
            Slot added = new Slot(true);
            cache.put(key, added);
            return added;
        } finally {
            insertion.unlock();
        }
    }

    /** Removes the slots that hold no valid token and are not in use; a locked slot may be fetching right now. */
    private void removeSlotsWithoutValidToken() {
        Instant now = clock.instant();
        cache.forEach((key, slot) -> {
            if (!slot.lock.tryLock()) {
                return;
            }
            try {
                if (slot.validTokenAt(now) == null) {
                    cache.remove(key, slot);
                }
            } finally {
                slot.lock.unlock();
            }
        });
    }

    /**
     * Drops the cached token of a configuration, so that the next {@link #accessToken} call fetches a new one.
     *
     * @param auth the configuration
     */
    public void invalidate(OAuth2Auth auth) {
        CacheKey key = CacheKey.of(auth);
        Slot slot = cache.get(key);
        if (slot == null) {
            return;
        }
        slot.lock.lock();
        try {
            slot.token = null;
            cache.remove(key, slot);
        } finally {
            slot.lock.unlock();
        }
    }

    private CachedToken fetch(OAuth2Auth auth) throws IOException, InterruptedException {
        URI tokenUrl = TrustBoundary.requireAllowedUrl(auth.tokenUrl(), Transport.HTTP, CONTEXT);
        Reply reply = send(basicRequest(tokenUrl, auth), tokenUrl);
        if (reply.status() == BAD_REQUEST || reply.status() == UNAUTHORIZED) {
            reply = send(bodyRequest(tokenUrl, auth), tokenUrl);
        }
        if (reply.status() / STATUS_CLASS_DIVISOR != SUCCESS_CLASS) {
            throw new UtcpException(CONTEXT + " to " + TrustBoundary.redact(tokenUrl) + " failed with status "
                    + reply.status() + errorCode(reply.body()));
        }
        return parse(reply.body(), tokenUrl);
    }

    private Reply send(HttpRequest request, URI tokenUrl) throws IOException, InterruptedException {
        HttpResponse<InputStream> response = httpClient.sendWithoutRedirect(request, HttpResponse.BodyHandlers
                .ofInputStream(), CONTEXT);
        return new Reply(response.statusCode(), readBody(response.body(), tokenUrl));
    }

    /**
     * Reads a response body of at most {@link #MAX_RESPONSE_SIZE} bytes. One byte more is read to detect a longer body,
     * and the stream is closed either way, which abandons the rest of a longer body.
     */
    private static String readBody(InputStream body, URI tokenUrl) throws IOException {
        try (body) {
            byte[] bytes = body.readNBytes(MAX_RESPONSE_SIZE + 1);
            if (bytes.length > MAX_RESPONSE_SIZE) {
                throw new UtcpException(CONTEXT + " to " + TrustBoundary.redact(tokenUrl)
                        + " returned a body longer than " + MAX_RESPONSE_SIZE + " bytes");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private HttpRequest basicRequest(URI tokenUrl, OAuth2Auth auth) {
        // RFC 6749, section 2.3.1: the client id and secret are form-encoded before they are joined and encoded.
        String credentials = formEncode(auth.clientId()) + ":" + formEncode(auth.clientSecret());
        String header = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
        return request(tokenUrl, form(auth, false)).header("Authorization", header).build();
    }

    private HttpRequest bodyRequest(URI tokenUrl, OAuth2Auth auth) {
        return request(tokenUrl, form(auth, true)).build();
    }

    private HttpRequest.Builder request(URI tokenUrl, String form) {
        return HttpRequest.newBuilder(tokenUrl)
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8));
    }

    private static String form(OAuth2Auth auth, boolean withCredentials) {
        StringJoiner form = new StringJoiner("&");
        form.add("grant_type=client_credentials");
        if (withCredentials) {
            form.add("client_id=" + formEncode(auth.clientId()));
            form.add("client_secret=" + formEncode(auth.clientSecret()));
        }
        String scope = auth.scope();
        if (scope != null && !scope.isEmpty()) {
            form.add("scope=" + formEncode(scope));
        }
        return form.toString();
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private CachedToken parse(String body, URI tokenUrl) {
        Map<String, Object> json;
        try {
            json = codec.parseJsonObject(body);
        } catch (UtcpSerializerValidationException e) {
            throw new UtcpException(CONTEXT + " to " + TrustBoundary.redact(tokenUrl)
                    + " returned a body that is not a JSON object", e);
        }
        Object token = json.get("access_token");
        if (!(token instanceof String value) || !isVisibleAscii(value)) {
            throw new UtcpException(CONTEXT + " to " + TrustBoundary.redact(tokenUrl)
                    + " did not return an access_token that is a non-empty string of visible ASCII");
        }
        Duration lifetime = lifetime(json.get("expires_in"), tokenUrl);
        if (lifetime == null) {
            return new CachedToken(value, null);
        }
        Duration margin = lifetime.dividedBy(REFRESH_MARGIN_LIFETIME_DIVISOR);
        if (margin.compareTo(MAX_REFRESH_MARGIN) > 0) {
            margin = MAX_REFRESH_MARGIN;
        }
        return new CachedToken(value, clock.instant().plus(lifetime).minus(margin));
    }

    private static @Nullable Duration lifetime(@Nullable Object expiresIn, URI tokenUrl) {
        if (expiresIn == null) {
            return null;
        }
        long seconds;
        if (expiresIn instanceof Number number && number.doubleValue() == Math.rint(number.doubleValue())) {
            seconds = number.longValue();
        } else if (expiresIn instanceof String text && isShortInteger(text)) {
            seconds = Long.parseLong(text);
        } else {
            throw new UtcpException(CONTEXT + " to " + TrustBoundary.redact(tokenUrl)
                    + " returned an expires_in that is not an integer");
        }
        return Duration.ofSeconds(Math.clamp(seconds, 0, MAX_LIFETIME_SECONDS));
    }

    /**
     * Tells whether a text is an optional minus sign followed by one to 18 ASCII digits, which always fits a long.
     *
     * @param text the text
     * @return {@code true} for such a text
     */
    static boolean isShortInteger(String text) {
        int digitsStart = 0;
        if (text.startsWith("-")) {
            digitsStart = 1;
        }
        int digits = text.length() - digitsStart;
        if (digits < 1 || digits > MAX_INTEGER_DIGITS) {
            return false;
        }
        return text.chars().skip(digitsStart).allMatch(c -> c >= '0' && c <= '9');
    }

    private static boolean isVisibleAscii(String value) {
        return !value.isEmpty() && value.chars().allMatch(c -> c >= FIRST_VISIBLE_ASCII && c <= LAST_VISIBLE_ASCII);
    }

    private String errorCode(String body) {
        try {
            Object error = codec.parseJsonObject(body).get("error");
            if (error instanceof String code && isVisibleAscii(code) && code.length() <= MAX_ERROR_CODE_LENGTH) {
                return " (error " + code + ")";
            }
        } catch (UtcpSerializerValidationException e) {
            // The body is not an RFC 6749 error response; the status alone is reported.
        }
        return "";
    }

    /** A response status and its body text. */
    private record Reply(int status, String body) {
    }

    /**
     * The full credential configuration a token belongs to, with the client secret replaced by its SHA-256 digest, so
     * that the long-lived cache does not hold the secret.
     */
    private record CacheKey(String tokenUrl, String clientId, String clientSecretDigest, @Nullable String scope) {

        /**
         * Returns the key of a configuration.
         *
         * @param auth the configuration
         * @return the key
         */
        static CacheKey of(OAuth2Auth auth) {
            return new CacheKey(auth.tokenUrl(), auth.clientId(), sha256(auth.clientSecret()), auth.scope());
        }

        private static String sha256(String text) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
                return Base64.getEncoder().encodeToString(digest);
            } catch (NoSuchAlgorithmException e) {
                // Every Java SE implementation must support SHA-256 (MessageDigest class documentation).
                throw new IllegalStateException("SHA-256 is not available", e);
            }
        }
    }

    /** A token and the instant from which it must be refreshed, or {@code null} when it does not expire. */
    private record CachedToken(String value, @Nullable Instant refreshAt) {

        /**
         * Tells whether the token may still be used.
         *
         * @param now the current instant
         * @return {@code true} before the refresh instant
         */
        boolean isValidAt(Instant now) {
            return refreshAt == null || now.isBefore(refreshAt);
        }
    }

    /**
     * The cache entry of one configuration; the lock makes concurrent first requests share one fetch. An unshared slot
     * is never in the cache and serves one call when the cache is full.
     */
    private static final class Slot {

        private final ReentrantLock lock = new ReentrantLock();

        private final boolean shared;

        private @Nullable CachedToken token;

        Slot(boolean shared) {
            this.shared = shared;
        }

        /**
         * Returns the token if it may still be used; the caller holds the lock.
         *
         * @param now the current instant
         * @return the token, or {@code null} when the slot has none or it must be refreshed
         */
        @Nullable
        String validTokenAt(Instant now) {
            CachedToken current = token;
            if (current == null || !current.isValidAt(now)) {
                return null;
            }
            return current.value();
        }
    }
}
