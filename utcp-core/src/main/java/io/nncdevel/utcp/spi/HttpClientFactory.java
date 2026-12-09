package io.nncdevel.utcp.spi;

import java.net.http.HttpClient;

/**
 * Supplies {@link HttpClient} builders preconfigured with the user's network settings, such as the proxy, proxy
 * authentication and connect timeout.
 *
 * <p>
 * Every HTTP-based protocol (HTTP, SSE, streamable HTTP, MCP over HTTP, WebSocket) creates its clients through the
 * factory of its registry, so that one setting covers all of them. A protocol adds its own settings to the returned
 * builder, for example {@code followRedirects(HttpClient.Redirect.NEVER)}, and must not replace the proxy selector or
 * the authenticator. Implementations are safe for concurrent use.
 */
public interface HttpClientFactory {

    /**
     * Returns a new builder with the network settings applied. Each call returns a fresh builder, so changes a caller
     * makes do not affect other callers.
     *
     * @return a new builder
     */
    HttpClient.Builder newBuilder();
}
