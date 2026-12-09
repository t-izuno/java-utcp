package io.nncdevel.utcp.file.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A JDK HTTP server bound to the loopback address on a free port that answers every request with one fixed response and
 * records the requests, for the HTTP tools converted from OpenAPI documents.
 */
final class LoopbackHttpServer implements AutoCloseable {

    /**
     * A recorded request.
     *
     * @param method the request method
     * @param uri the request URI with its query
     * @param apiKey the value of the {@code X-API-Key} header, or an empty string
     */
    record Request(String method, String uri, String apiKey) {
    }

    private final HttpServer server;
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    LoopbackHttpServer(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> respond(exchange, status, body));
        server.start();
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            exchange.getRequestBody().readAllBytes();
            String apiKey = exchange.getRequestHeaders().getFirst("X-API-Key");
            requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(), apiKey == null
                    ? ""
                    : apiKey));
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    /** Returns the base URL, without a trailing slash. */
    String baseUrl() {
        return "http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort();
    }

    /** Returns the requests received so far, in order. */
    List<Request> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
