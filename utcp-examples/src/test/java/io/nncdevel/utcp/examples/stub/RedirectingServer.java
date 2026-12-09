package io.nncdevel.utcp.examples.stub;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;

/** A loopback HTTP server that answers every request with a redirect to one location. */
public final class RedirectingServer implements AutoCloseable {

    private final HttpServer server;

    private RedirectingServer(HttpServer server) {
        this.server = server;
    }

    /**
     * Starts a server that redirects every request with {@code 302}.
     *
     * @param location the {@code Location} of every answer
     * @return the started server
     */
    public static RedirectingServer redirectingTo(String location) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                exchange.getResponseHeaders().add("Location", location);
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.start();
            return new RedirectingServer(server);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Returns the base URL of the server.
     *
     * @return {@code http://127.0.0.1:<port>}
     */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
