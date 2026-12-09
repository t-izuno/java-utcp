package io.nncdevel.utcp.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.json.schema.jackson3.DefaultJsonSchemaValidator;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import io.nncdevel.utcp.data.auth.OAuth2Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.security.HeaderValidator;
import io.nncdevel.utcp.security.OAuth2TokenClient;
import io.nncdevel.utcp.security.TrustBoundary;
import io.nncdevel.utcp.spi.HttpClientFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Opens initialized MCP client sessions for server entries, over stdio or streamable HTTP.
 *
 * <p>
 * HTTP sessions use a client built from the registry's {@link HttpClientFactory}, so the user's proxy, proxy
 * authentication, and connect timeout apply, and never follow redirects. Server URLs are checked against the
 * destination rule before any connection is made ({@code docs/security.md}, "Client-Enforced Trust Boundary").
 *
 * <p>
 * Instances are thread-safe.
 */
final class McpConnector {

    private static final Logger LOG = LoggerFactory.getLogger(McpConnector.class);

    private static final String AUTHORIZATION = McpServerConfig.Http.AUTHORIZATION;

    private static final String BEARER = "Bearer ";

    private static final String CLIENT_NAME = "java-utcp";

    private static final String UNKNOWN_VERSION = "unknown";

    private final HttpClientFactory httpClientFactory;

    private final OAuth2TokenClient tokenClient;

    private final McpJsonMapper mapper;

    private final DefaultJsonSchemaValidator schemaValidator;

    private final Duration requestTimeout;

    /** The connect timeout of the user's factory, or {@code null} when the factory sets none. */
    private final @Nullable Duration connectTimeout;

    /**
     * Creates a connector.
     *
     * @param httpClientFactory the factory of the user's HTTP client settings
     * @param tokenClient the client that fetches and caches OAuth2 tokens
     * @param jsonMapper the Jackson mapper the SDK uses for MCP messages
     * @param requestTimeout how long to wait for the initialization and for each response
     */
    McpConnector(HttpClientFactory httpClientFactory, OAuth2TokenClient tokenClient, JsonMapper jsonMapper,
            Duration requestTimeout) {
        this.httpClientFactory = Objects.requireNonNull(httpClientFactory, "httpClientFactory");
        this.tokenClient = Objects.requireNonNull(tokenClient, "tokenClient");
        this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
        this.mapper = new JacksonMcpJsonMapper(jsonMapper);
        this.schemaValidator = new DefaultJsonSchemaValidator(jsonMapper);
        this.connectTimeout = factoryConnectTimeout(httpClientFactory);
    }

    /**
     * Returns the SDK mapper, for converting MCP records into plain values.
     *
     * @return the mapper
     */
    McpJsonMapper mapper() {
        return mapper;
    }

    /**
     * Opens and initializes a session.
     *
     * @param serverName the server name, for messages
     * @param server the server entry, with variables already substituted
     * @param auth the OAuth2 credentials to send as the bearer token, or {@code null}; used only for HTTP servers
     * @param rootDir the directory that relative working directories are resolved against
     * @return the initialized session and the action that refreshes its bearer token
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the server URL or the token URL is not allowed
     * @throws RuntimeException if the server cannot be started, reached, or initialized
     */
    Connected connect(String serverName, McpServerConfig server, @Nullable OAuth2Auth auth, Path rootDir) {
        BearerToken bearer = bearerToken(server, auth);
        McpClientTransport transport = switch (server) {
            case McpServerConfig.Stdio stdio -> stdioTransport(serverName, stdio, rootDir);
            case McpServerConfig.Http http -> httpTransport(serverName, http, bearer);
        };
        McpSyncClient client = McpClient.sync(transport)
                .clientInfo(McpSchema.Implementation.builder(CLIENT_NAME, clientVersion()).build())
                .jsonSchemaValidator(schemaValidator)
                .requestTimeout(requestTimeout)
                .initializationTimeout(requestTimeout)
                .build();
        try {
            client.initialize();
            return new Connected(client, refreshAction(bearer));
        } catch (RuntimeException e) {
            close(serverName, client);
            throw e;
        }
    }

    /**
     * Drops the cached token of a configuration, after a session that used it failed.
     *
     * @param auth the configuration
     */
    void invalidate(OAuth2Auth auth) {
        tokenClient.invalidate(auth);
    }

    /**
     * Closes a session, logging instead of throwing when the server does not shut down cleanly.
     *
     * @param serverName the server name, for messages
     * @param client the session
     */
    static void close(String serverName, McpSyncClient client) {
        try {
            if (!client.closeGracefully()) {
                client.close();
            }
        } catch (RuntimeException e) {
            LOG.warn("Closing the session of MCP server '{}' failed", serverName, e);
        }
    }

    /** Returns the bearer token to send to an HTTP server without credentials of its own, or {@code null}. */
    private @Nullable BearerToken bearerToken(McpServerConfig server, @Nullable OAuth2Auth auth) {
        if (auth == null || !(server instanceof McpServerConfig.Http http) || http.hasOwnCredentials()) {
            return null;
        }
        return new BearerToken(auth);
    }

    private static Runnable refreshAction(@Nullable BearerToken bearer) {
        if (bearer == null) {
            return Connected.NO_CREDENTIALS;
        }
        return bearer::refresh;
    }

    private McpClientTransport stdioTransport(String serverName, McpServerConfig.Stdio stdio, Path rootDir) {
        ServerParameters parameters = ServerParameters.builder(stdio.command())
                .args(stdio.args())
                .env(stdio.env())
                .build();
        Path directory = rootDir;
        String cwd = stdio.cwd();
        if (cwd != null) {
            directory = rootDir.resolve(cwd);
        }
        IsolatedStdioTransport transport = new IsolatedStdioTransport(parameters, mapper, directory);
        transport.setStdErrorHandler(line -> LOG.debug("MCP server '{}' stderr: {}", serverName, line));
        return transport;
    }

    private McpClientTransport httpTransport(String serverName, McpServerConfig.Http http,
            @Nullable BearerToken bearer) {
        String context = "MCP server '" + serverName + "'";
        URI url = allowedHttpUrl(http.url(), context);
        if (bearer != null) {
            // Fetching the token here validates the token endpoint and fails before the server is dialed.
            bearer.refresh();
        }
        HttpRequest.Builder requests = HttpRequest.newBuilder();
        http.headers().forEach((name, value) -> {
            HeaderValidator.requireValid(name, value);
            requests.header(name, value);
        });
        if (http.authToken() != null) {
            HeaderValidator.requireValid(AUTHORIZATION, BEARER + http.authToken());
            requests.header(AUTHORIZATION, BEARER + http.authToken());
        }
        HttpClientStreamableHttpTransport.Builder builder = HttpClientStreamableHttpTransport.builder(url.toString())
                .endpoint(url.toString())
                .jsonMapper(mapper)
                .clientBuilder(httpClientBuilder())
                .requestBuilder(requests);
        if (connectTimeout != null) {
            builder.connectTimeout(connectTimeout);
        }
        if (bearer != null) {
            builder.addHttpRequestCustomizer((request, method, uri, body, transportContext) -> request.setHeader(
                    AUTHORIZATION, bearer.header()));
        }
        return builder.build();
    }

    /**
     * Validates a server URL. The specification lets MCP clients reach {@code ws}/{@code wss} servers through a
     * WebSocket connector ({@code docs/protocols/mcp.md}, "Security Features"), but the MCP Java SDK has no WebSocket
     * client transport; such URLs are still checked against the destination rule first, so that a forbidden URL is
     * reported as such, and then refused as unsupported.
     */
    private static URI allowedHttpUrl(String url, String context) {
        String lower = url.toLowerCase(Locale.ROOT);
        TrustBoundary.Transport websocket = TrustBoundary.Transport.WEBSOCKET;
        if (lower.startsWith(websocket.secureScheme() + ":") || lower.startsWith(websocket.plainScheme() + ":")) {
            URI allowed = TrustBoundary.requireAllowedUrl(url, websocket, context);
            throw new UtcpException(context + " uses a WebSocket URL, which this implementation does not support: "
                    + TrustBoundary.redact(allowed));
        }
        return TrustBoundary.requireAllowedUrl(url, TrustBoundary.Transport.HTTP, context);
    }

    /**
     * Returns the user's builder with the protocol's own settings. Redirects are never followed: the SDK sends every
     * request to the configured endpoint, so a redirect would only move credentials to another origin, and refusing it
     * keeps the trust boundary without revalidating each hop. HTTP/1.1 is the SDK's own default for this transport.
     */
    private HttpClient.Builder httpClientBuilder() {
        return httpClientFactory.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1);
    }

    private String accessToken(OAuth2Auth auth) {
        try {
            return tokenClient.accessToken(auth);
        } catch (IOException e) {
            throw new UncheckedIOException("OAuth2 token request failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("Interrupted while requesting an OAuth2 token", e);
        }
    }

    /**
     * Reads the connect timeout the user configured in the factory. The SDK transport builder always sets a connect
     * timeout on the client builder it is given (10 seconds unless told otherwise), which would replace the user's
     * value; an {@link HttpClient.Builder} does not expose its settings, so a client is built once to read it.
     */
    private static @Nullable Duration factoryConnectTimeout(HttpClientFactory factory) {
        try (HttpClient probe = factory.newBuilder().build()) {
            return probe.connectTimeout().orElse(null);
        }
    }

    private static String clientVersion() {
        String version = McpConnector.class.getPackage().getImplementationVersion();
        return Objects.requireNonNullElse(version, UNKNOWN_VERSION);
    }

    /**
     * An initialized session and the action to run before each request made through it.
     *
     * @param client the session
     * @param refreshCredentials refreshes the bearer token the session sends; does nothing without OAuth2
     */
    record Connected(McpSyncClient client, Runnable refreshCredentials) {

        /** The refresh action of a session without OAuth2. */
        static final Runnable NO_CREDENTIALS = () -> {
        };
    }

    /**
     * The OAuth2 bearer token of one session.
     *
     * <p>
     * The SDK runs its request hooks on its own threads, where blocking on a token request is not allowed (the SDK
     * deprecated the blocking hook setter for that reason). The token is therefore fetched on the calling thread by
     * {@link #refresh()}, before each operation, and the hook only reads the latest value. Requests the SDK sends on
     * its own, such as closing the session, reuse the latest token.
     */
    private final class BearerToken {

        private final OAuth2Auth auth;

        private final AtomicReference<String> value = new AtomicReference<>("");

        /**
         * Creates an empty holder.
         *
         * @param auth the credentials the token is requested with
         */
        BearerToken(OAuth2Auth auth) {
            this.auth = auth;
        }

        /** Fetches the token, from the token client's cache when it is still valid. */
        void refresh() {
            value.set(accessToken(auth));
        }

        /**
         * Returns the {@code Authorization} header value.
         *
         * @return {@code Bearer} and the latest token
         */
        String header() {
            return BEARER + value.get();
        }
    }

    /**
     * A stdio transport that starts the server in a working directory and with a minimal environment.
     *
     * <p>
     * {@link ServerParameters} already holds the SDK's default inherited variables (such as {@code PATH} and
     * {@code HOME}) plus the configured {@code env}, but the SDK adds them to a {@link ProcessBuilder} that inherits
     * the whole environment of this process. Clearing it first keeps the credentials of the host process out of MCP
     * servers, which receive only what the manual passes explicitly.
     */
    private static final class IsolatedStdioTransport extends StdioClientTransport {

        private final Path directory;

        /**
         * Creates the transport.
         *
         * @param parameters the command, arguments, and environment
         * @param mapper the SDK mapper
         * @param directory the working directory of the process
         */
        IsolatedStdioTransport(ServerParameters parameters, McpJsonMapper mapper, Path directory) {
            super(parameters, mapper);
            this.directory = directory;
        }

        @Override
        protected ProcessBuilder getProcessBuilder() {
            ProcessBuilder builder = new ProcessBuilder().directory(directory.toFile());
            builder.environment().clear();
            return builder;
        }
    }
}
