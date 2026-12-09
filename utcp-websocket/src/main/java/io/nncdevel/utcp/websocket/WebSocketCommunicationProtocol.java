package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.SecureHttpClient;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.security.TrustBoundary.Transport;
import io.nncdevel.utcp.spi.ArgumentPlaceholders;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.websocket.WebSocketCallTemplate.ResponseFormat;
import io.nncdevel.utcp.websocket.WebSocketSession.BinaryMessage;
import io.nncdevel.utcp.websocket.WebSocketSession.Closed;
import io.nncdevel.utcp.websocket.WebSocketSession.Event;
import io.nncdevel.utcp.websocket.WebSocketSession.Failed;
import io.nncdevel.utcp.websocket.WebSocketSession.TextMessage;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * The {@code websocket} communication protocol.
 *
 * <p>
 * The behavior follows {@code WebSocketCommunicationProtocol} of the specification's API reference:
 *
 * <ul>
 * <li><b>Manual discovery</b> opens a connection, sends <code>{"type": "utcp"}</code>, and reads the first message as a
 * UTCP manual. Tools without a {@code tool_call_template} use the manual call template. The connection is closed
 * afterwards. A manual discovered from a non-loopback origin may not declare loopback tool or token URLs
 * ({@code docs/security.md}).
 * <li><b>Tool calls</b> send one message built from the {@code message} template and return the next message, converted
 * by {@code response_format}. Without a template the arguments are sent as one JSON object; a string template is filled
 * by {@link ArgumentPlaceholders#replaceInText}, and an object template by
 * {@link ArgumentPlaceholders#replaceInJsonValue} and then written as JSON, so the JSON writer escapes every inserted
 * string. Arguments named in {@code header_fields} become handshake headers and are left out of the default message.
 * <li><b>Streaming calls</b> open a dedicated connection, send the message, and yield every message until the server
 * closes the connection. Closing the stream closes the connection.
 * </ul>
 *
 * <p>
 * A message may be at most 16 MiB long (see {@link WebSocketSession}); a tool call returns one message, so this is also
 * the limit of its whole response. A streaming call applies it to each message.
 *
 * <p>
 * A thread interrupted during a call gets a {@link UtcpException} with its interrupt status set again; the connection
 * the call used is closed, because its response may still arrive.
 *
 * <p>
 * With {@code keep_alive} (the default), tool calls with the same handshake share one connection; calls on it take
 * turns, because WebSocket messages carry no request identifier that would match a response to its request. Messages
 * that arrive while no call waits are dropped before the next call, and a connection whose call failed or timed out is
 * closed, so that a late response is never taken as the answer to a later call. The client does not send heartbeat
 * pings; an unusable kept-alive connection is replaced on the next call. At most 16 connections are kept, and one
 * unused for 60 seconds is closed by the next call; when the pool is full, the connection unused for the longest time
 * is closed, and when all are in use, the call opens a connection of its own and closes it afterwards. The remaining
 * kept-alive connections are released when the protocol is closed, which the client does when it is closed.
 *
 * <p>
 * Authentication is applied to the opening handshake: an API key as a header, query parameter, or cookie, Basic as an
 * {@code Authorization} header, and OAuth2 (client credentials) as a bearer token fetched through
 * {@link OAuth2TokenClient}. A handshake rejected with {@code 401} drops the cached OAuth2 token, so the next call
 * fetches a new one; the call itself fails without retrying. Connections are opened by {@link WebSocketConnector},
 * which enforces the trust boundary.
 *
 * <p>
 * The protocol holds connections, so it is registered as a factory and every client gets its own instance. Instances
 * are thread-safe.
 */
public final class WebSocketCommunicationProtocol implements CommunicationProtocol {

    private static final String DISCOVERY_MESSAGE = "{\"type\":\"utcp\"}";

    private static final String DISCOVERY_CONTEXT = "manual discovery";

    private static final String TOOL_CONTEXT = "tool invocation";

    private static final int UNAUTHORIZED = 401;

    /**
     * The most kept-alive connections a protocol holds. A pool entry exists per distinct handshake, and header fields
     * or credentials can differ on every call, so an unbounded pool would keep a connection open per call.
     */
    static final int MAX_POOLED_CONNECTIONS = 16;

    /** How long a kept-alive connection may stay unused before the next call closes it. */
    static final Duration IDLE_TIMEOUT = Duration.ofSeconds(60);

    private final int maxPooledConnections;

    private final long idleTimeoutNanos;

    private final UtcpRegistry registry;

    private final JsonCodec codec;

    private final HttpClient httpClient;

    private final WebSocketConnector connector;

    private final OAuth2TokenClient tokenClient;

    @SharedMutableState(reason = "Kept-alive connections of this client's calls, keyed by the full handshake (URL,"
            + " headers including credentials, subprotocol), so calls with different credentials never share a"
            + " connection. The map is concurrent and each entry serializes the calls on its connection with a lock.")
    private final ConcurrentHashMap<HandshakeRequest, PooledConnection> pool = new ConcurrentHashMap<>();

    @SharedMutableState(reason = "Set once by close(); volatile so that calls on other threads stop pooling afterwards.")
    private volatile boolean closed;

    /**
     * Creates a protocol for one client.
     *
     * <p>
     * The handshake client comes from the registry's {@link io.nncdevel.utcp.spi.HttpClientFactory}, so the user's
     * proxy and connect timeout apply; automatic redirects are turned off because {@link WebSocketConnector} validates
     * every hop itself.
     *
     * @param registry the registry, which supplies the JSON codec, the HTTP client factory, and the serializers of the
     *     manual
     */
    public WebSocketCommunicationProtocol(UtcpRegistry registry) {
        this(registry, MAX_POOLED_CONNECTIONS, IDLE_TIMEOUT);
    }

    /**
     * Creates a protocol with other pool limits, so that tests can reach them without opening
     * {@value #MAX_POOLED_CONNECTIONS} connections or waiting {@link #IDLE_TIMEOUT}.
     *
     * @param registry the registry
     * @param maxPooledConnections the most kept-alive connections held
     * @param idleTimeout how long a kept-alive connection may stay unused
     */
    WebSocketCommunicationProtocol(UtcpRegistry registry, int maxPooledConnections, Duration idleTimeout) {
        this.maxPooledConnections = maxPooledConnections;
        this.idleTimeoutNanos = idleTimeout.toNanos();
        this.registry = registry;
        this.codec = registry.jsonCodec();
        this.httpClient = registry.httpClientFactory().newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.connector = new WebSocketConnector(httpClient);
        this.tokenClient = new OAuth2TokenClient(new SecureHttpClient(httpClient), codec);
    }

    @Override
    public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        WebSocketCallTemplate template = requireTemplate(manualCallTemplate);
        Duration timeout = Duration.ofSeconds(template.timeout());
        try (WebSocketSession session = connect(handshakeRequest(template, Map.of()), template, timeout,
                DISCOVERY_CONTEXT)) {
            session.sendText(DISCOVERY_MESSAGE, timeout);
            String text = switch (session.nextEvent(timeout)) {
                case TextMessage message -> message.text();
                case BinaryMessage message -> decodeUtf8(message.bytes());
                case Closed c -> throw new UtcpException("The server closed the connection without sending a manual"
                        + " (status " + c.statusCode() + ")");
                case Failed f -> throw connectionFailed(f);
            };
            UtcpManual manual = registry.manualFromMap(codec.parseJsonObject(text), template);
            TrustBoundary.requireNoLoopbackDeclarations(session.uri(), manual, registry, "manual '" + template.name()
                    + "'");
            return RegisterManualResult.discovered(template, manual, session.uri());
        } catch (UtcpException | IOException e) {
            return RegisterManualResult.failure(template, List.of(describe(e)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return RegisterManualResult.failure(template, List.of("Interrupted during manual discovery"));
        }
    }

    /**
     * Does nothing. Kept-alive connections are keyed by handshake rather than by manual and may be shared by tools of
     * several manuals; they are released when the protocol is closed.
     *
     * @param caller the client
     * @param manualCallTemplate the call template of the manual
     */
    @Override
    public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
        requireTemplate(manualCallTemplate);
    }

    /**
     * Calls a tool.
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool; must be a {@link WebSocketCallTemplate}
     * @return the response message converted by {@code response_format}
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if a URL, redirect, or header violates the trust
     *     boundary
     * @throws UtcpException if the connection fails, the server closes it before responding, no response arrives within
     *     the timeout, or the response cannot be converted
     * @throws IllegalArgumentException if the call template is not a {@link WebSocketCallTemplate}
     */
    @Override
    public @Nullable Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        WebSocketCallTemplate template = requireTemplate(toolCallTemplate);
        Duration timeout = Duration.ofSeconds(template.timeout());
        try {
            HandshakeRequest request = handshakeRequest(template, toolArgs);
            String message = message(template, toolArgs);
            if (!template.keepAlive()) {
                return singleExchange(request, template, message, timeout);
            }
            return pooledExchange(request, template, message, timeout);
        } catch (IOException e) {
            throw new UtcpException("WebSocket tool call '" + toolName + "' failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("WebSocket tool call '" + toolName + "' was interrupted", e);
        }
    }

    /**
     * Calls a tool and streams every message the server sends until it closes the connection.
     *
     * @param caller the client
     * @param toolName the tool name, {@code manual.tool}
     * @param toolArgs the arguments
     * @param toolCallTemplate the call template of the tool; must be a {@link WebSocketCallTemplate}
     * @return the stream; reading throws {@link UtcpException} when no message arrives within the timeout or the
     * connection fails
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if a URL, redirect, or header violates the trust
     *     boundary
     * @throws UtcpException if the connection cannot be opened or the message cannot be sent
     * @throws IllegalArgumentException if the call template is not a {@link WebSocketCallTemplate}
     */
    @Override
    public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
            CallTemplate toolCallTemplate) {
        WebSocketCallTemplate template = requireTemplate(toolCallTemplate);
        Duration timeout = Duration.ofSeconds(template.timeout());
        try {
            HandshakeRequest request = handshakeRequest(template, toolArgs);
            String message = message(template, toolArgs);
            WebSocketSession session = connect(request, template, timeout, TOOL_CONTEXT);
            try {
                session.sendText(message, timeout);
            } catch (UtcpException | InterruptedException e) {
                session.close();
                throw e;
            }
            return new MessageStream(session, timeout, template.responseFormat());
        } catch (IOException e) {
            throw new UtcpException("WebSocket tool call '" + toolName + "' failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("WebSocket tool call '" + toolName + "' was interrupted", e);
        }
    }

    /** Closes every kept-alive connection and the handshake client. */
    @Override
    public void close() {
        closed = true;
        for (PooledConnection connection : pool.values()) {
            connection.discard();
        }
        pool.clear();
        httpClient.shutdownNow();
    }

    /**
     * Opens a connection. A {@code 401} answer to the handshake drops the cached OAuth2 token of the template, so that
     * the next call fetches a new one instead of failing with the same token until it expires.
     */
    private WebSocketSession connect(HandshakeRequest request, WebSocketCallTemplate template, Duration timeout,
            String context) throws InterruptedException {
        try {
            return connector.connect(request, timeout, context);
        } catch (HandshakeRejectedException e) {
            if (e.statusCode() == UNAUTHORIZED && template.auth() instanceof OAuth2Auth oauth2) {
                tokenClient.invalidate(oauth2);
                throw new UtcpException(e.getMessage() + "; the cached OAuth2 token was dropped, so the next call"
                        + " fetches a new one", e);
            }
            throw e;
        }
    }

    /**
     * Runs the exchange on the kept-alive connection of the handshake. When the pool is full and no connection can be
     * evicted because all are in use, the call opens a connection of its own instead of waiting.
     */
    private @Nullable Object pooledExchange(HandshakeRequest request, WebSocketCallTemplate template, String message,
            Duration timeout) throws InterruptedException {
        while (true) {
            if (closed) {
                throw protocolClosed();
            }
            evictIdleConnections();
            PooledConnection connection = pooledConnection(request);
            if (connection == null) {
                return singleExchange(request, template, message, timeout);
            }
            connection.lock.lockInterruptibly();
            try {
                // close() may have run since the check above; it discards every connection it finds in the pool.
                if (closed) {
                    throw protocolClosed();
                }
                // An entry evicted while this call waited for its lock is no longer pooled; take a fresh one.
                if (!connection.discarded) {
                    return exchangeOn(connection, request, template, message, timeout);
                }
            } finally {
                connection.lock.unlock();
            }
        }
    }

    /** Runs one exchange on a pooled connection; the caller holds its lock. */
    private @Nullable Object exchangeOn(PooledConnection connection, HandshakeRequest request,
            WebSocketCallTemplate template, String message, Duration timeout) throws InterruptedException {
        try {
            WebSocketSession session = usableSession(connection, request, template, timeout);
            session.discardPendingMessages();
            Object result = exchange(session, message, timeout, template.responseFormat());
            connection.lastUsed = System.nanoTime();
            return result;
        } catch (UtcpException | InterruptedException e) {
            // A response may still be on its way and must not be read as the answer to the next call, and a failed
            // connect must not leave an entry behind.
            retire(request, connection);
            throw e;
        }
    }

    /** Returns the pool entry of a handshake, or {@code null} when the pool is full of connections in use. */
    private @Nullable PooledConnection pooledConnection(HandshakeRequest request) {
        PooledConnection existing = pool.get(request);
        if (existing != null) {
            return existing;
        }
        if (pool.size() >= maxPooledConnections && !evictLeastRecentlyUsed()) {
            return null;
        }
        return pool.computeIfAbsent(request, k -> new PooledConnection());
    }

    /**
     * Closes the connections unused for longer than the idle timeout. A connection the server has closed is not looked
     * for here: {@link #usableSession} replaces it when its handshake is used again, and until then it holds no open
     * socket, only its pool entry.
     */
    private void evictIdleConnections() {
        long now = System.nanoTime();
        pool.forEach((request, connection) -> tryRetire(request, connection,
                idle -> now - idle.lastUsed >= idleTimeoutNanos));
    }

    /**
     * Closes the connection unused for the longest time, unless it is in use; returns whether one was closed. The pool
     * may have been emptied by another call since its size was checked, so no entry at all closes nothing.
     */
    private boolean evictLeastRecentlyUsed() {
        return pool.entrySet().stream().min(Comparator.comparingLong(entry -> entry.getValue().lastUsed))
                .map(oldest -> tryRetire(oldest.getKey(), oldest.getValue(), unused -> true)).orElse(false);
    }

    /**
     * Retires a pool entry that meets a condition, checked under its lock, unless a call is using it; returns whether
     * it was retired.
     */
    private boolean tryRetire(HandshakeRequest request, PooledConnection connection,
            Predicate<PooledConnection> condition) {
        if (!connection.lock.tryLock()) {
            return false;
        }
        try {
            if (!condition.test(connection)) {
                return false;
            }
            retire(request, connection);
            return true;
        } finally {
            connection.lock.unlock();
        }
    }

    /** Closes the connection of an entry and removes the entry from the pool; the caller holds its lock. */
    private void retire(HandshakeRequest request, PooledConnection connection) {
        connection.discard();
        pool.remove(request, connection);
    }

    private @Nullable Object singleExchange(HandshakeRequest request, WebSocketCallTemplate template, String message,
            Duration timeout) throws InterruptedException {
        try (WebSocketSession session = connect(request, template, timeout, TOOL_CONTEXT)) {
            return exchange(session, message, timeout, template.responseFormat());
        }
    }

    /** Returns the pooled session, replacing it when it is missing or no longer usable; the caller holds the lock. */
    private WebSocketSession usableSession(PooledConnection connection, HandshakeRequest request,
            WebSocketCallTemplate template, Duration timeout) throws InterruptedException {
        WebSocketSession session = connection.session;
        if (session != null && session.isUsable()) {
            return session;
        }
        if (session != null) {
            session.close();
        }
        WebSocketSession fresh = connect(request, template, timeout, TOOL_CONTEXT);
        connection.session = fresh;
        return fresh;
    }

    private @Nullable Object exchange(WebSocketSession session, String message, Duration timeout,
            @Nullable ResponseFormat format) throws InterruptedException {
        session.sendText(message, timeout);
        return switch (session.nextEvent(timeout)) {
            case TextMessage text -> convertText(text.text(), format);
            case BinaryMessage binary -> convertBinary(binary.bytes(), format);
            case Closed c -> throw new UtcpException("The server closed the WebSocket connection before responding"
                    + " (status " + c.statusCode() + ")");
            case Failed f -> throw connectionFailed(f);
        };
    }

    private static UtcpException connectionFailed(Failed failed) {
        return new UtcpException("The WebSocket connection failed: " + failed.error().getMessage(), failed.error());
    }

    private static UtcpException protocolClosed() {
        return new UtcpException("The WebSocket protocol is closed");
    }

    /**
     * Builds the message of a tool call from the {@code message} template. Arguments named in {@code header_fields} go
     * into the handshake and are left out of the default message, but a template may still place them.
     */
    private String message(WebSocketCallTemplate template, Map<String, ?> args) {
        Object messageTemplate = template.message();
        if (messageTemplate == null) {
            return codec.writeJson(withoutHeaderFields(args, template));
        }
        if (messageTemplate instanceof String text) {
            return ArgumentPlaceholders.replaceInText(text, args, codec);
        }
        return codec.writeJson(ArgumentPlaceholders.replaceInJsonValue(messageTemplate, args, codec));
    }

    private @Nullable Object convertText(String text, @Nullable ResponseFormat format) {
        if (format == ResponseFormat.JSON) {
            return parseJson(text);
        }
        return text;
    }

    private @Nullable Object convertBinary(byte[] bytes, @Nullable ResponseFormat format) {
        if (format == ResponseFormat.JSON) {
            return parseJson(decodeUtf8(bytes));
        }
        if (format == ResponseFormat.TEXT) {
            return decodeUtf8(bytes);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private @Nullable Object parseJson(String text) {
        try {
            return codec.parseJson(text);
        } catch (UtcpException e) {
            throw new UtcpException("The WebSocket response is not valid JSON", e);
        }
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new UtcpException("The binary WebSocket message is not valid UTF-8", e);
        }
    }

    private HandshakeRequest handshakeRequest(WebSocketCallTemplate template, Map<String, ?> args)
            throws IOException, InterruptedException {
        URI uri = TrustBoundary.requireAllowedUrl(template.url(), Transport.WEBSOCKET, "WebSocket connection");
        Map<String, String> headers = new LinkedHashMap<>(template.headers());
        for (String field : template.headerFields()) {
            Object value = args.get(field);
            if (value != null) {
                headers.put(field, headerText(value));
            }
        }
        Auth auth = template.auth();
        switch (auth) {
            case ApiKeyAuth apiKey -> uri = withApiKey(uri, headers, apiKey);
            case BasicAuth basic -> headers.put("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    (basic.username() + ":" + basic.password()).getBytes(StandardCharsets.UTF_8)));
            case OAuth2Auth oauth2 -> headers.put("Authorization", "Bearer " + tokenClient.accessToken(oauth2));
            case null, default -> {
                // No authentication, or a type this protocol does not know: nothing is added to the handshake.
            }
        }
        return new HandshakeRequest(uri, headers, template.protocol(), CredentialLocations.of(auth));
    }

    /**
     * Puts an API key into the handshake; returns the URL, with the key as a query parameter when it goes there. A
     * switch expression rather than a statement, so that the compiler requires every location to be handled.
     */
    private static URI withApiKey(URI uri, Map<String, String> headers, ApiKeyAuth apiKey) {
        return switch (apiKey.location()) {
            case HEADER -> {
                headers.put(apiKey.varName(), apiKey.apiKey());
                yield uri;
            }
            case QUERY -> withQueryParameter(uri, apiKey.varName(), apiKey.apiKey());
            case COOKIE -> {
                headers.merge("Cookie", apiKey.varName() + "=" + apiKey.apiKey(),
                        (existing, added) -> existing + "; " + added);
                yield uri;
            }
        };
    }

    private String headerText(Object value) {
        if (value instanceof String text) {
            return text;
        }
        return codec.writeJson(value);
    }

    private static URI withQueryParameter(URI uri, String name, String value) {
        String base = uri.toString();
        int fragment = base.indexOf('#');
        if (fragment >= 0) {
            base = base.substring(0, fragment);
        }
        String separator = "&";
        if (uri.getRawQuery() == null) {
            separator = "?";
        }
        return URI.create(base + separator + URLEncoder.encode(name, StandardCharsets.UTF_8) + "="
                + URLEncoder.encode(value, StandardCharsets.UTF_8));
    }

    private static Map<String, ?> withoutHeaderFields(Map<String, ?> args, WebSocketCallTemplate template) {
        if (template.headerFields().isEmpty()) {
            return args;
        }
        Map<String, @Nullable Object> remaining = new LinkedHashMap<>(args);
        template.headerFields().forEach(remaining::remove);
        return remaining;
    }

    private static String describe(Exception e) {
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }

    private static WebSocketCallTemplate requireTemplate(CallTemplate callTemplate) {
        if (callTemplate instanceof WebSocketCallTemplate template) {
            return template;
        }
        throw new IllegalArgumentException("The websocket protocol cannot use a call template of type '"
                + callTemplate.callTemplateType() + "'");
    }

    /** A kept-alive connection and the lock that lets one call at a time use it. */
    private static final class PooledConnection {

        private final ReentrantLock lock = new ReentrantLock();

        private @Nullable WebSocketSession session;

        /** Set by {@link #discard()}, so that a call that obtained this entry before it was removed takes another. */
        private boolean discarded;

        /** When the last call on this connection completed, or when the entry was created. */
        private volatile long lastUsed = System.nanoTime();

        /** Closes the connection, waiting for a call in progress to finish first. */
        void discard() {
            lock.lock();
            try {
                WebSocketSession current = session;
                if (current != null) {
                    current.close();
                }
                session = null;
                discarded = true;
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Yields converted messages of a streaming call until the server closes the connection; closing it closes the
     * connection. A stream is read by one thread at a time, but not necessarily always the same one (virtual threads),
     * so the state is volatile.
     */
    private final class MessageStream implements ToolStream {

        private final WebSocketSession session;

        private final Duration timeout;

        private final @Nullable ResponseFormat format;

        private volatile boolean buffered;

        private volatile @Nullable Object next;

        private volatile boolean finished;

        MessageStream(WebSocketSession session, Duration timeout, @Nullable ResponseFormat format) {
            this.session = session;
            this.timeout = timeout;
            this.format = format;
        }

        @Override
        public boolean hasNext() {
            if (buffered) {
                return true;
            }
            if (finished) {
                return false;
            }
            Event event;
            try {
                event = session.nextEvent(timeout);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                finish();
                throw new UtcpException("Interrupted while waiting for a WebSocket message", e);
            } catch (UtcpException e) {
                finish();
                throw e;
            }
            switch (event) {
                case TextMessage text -> buffer(convertText(text.text(), format));
                case BinaryMessage binary -> buffer(convertBinary(binary.bytes(), format));
                case Closed c -> finish();
                case Failed f -> {
                    finish();
                    throw connectionFailed(f);
                }
            }
            return buffered;
        }

        @Override
        public @Nullable Object next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            buffered = false;
            Object value = next;
            next = null;
            return value;
        }

        /** Drops a message read ahead by {@link #hasNext()}, so that nothing is returned after closing. */
        @Override
        public void close() {
            buffered = false;
            next = null;
            finish();
        }

        private void buffer(@Nullable Object value) {
            next = value;
            buffered = true;
        }

        private void finish() {
            finished = true;
            session.close();
        }
    }
}
