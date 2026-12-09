package io.nncdevel.utcp.http.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * A JDK HTTP server bound to the loopback address on a free port. It records every request and answers with the handler
 * registered for the path.
 */
final class LoopbackServer implements AutoCloseable {

    private static final Pattern PAIR_SEPARATOR = Pattern.compile("&");

    /** A recorded request. */
    record Request(String method, String path, String rawQuery, Map<String, List<String>> headers, String body) {

        Optional<String> header(String name) {
            return headers.entrySet()
                    .stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().getFirst())
                    .findFirst();
        }

        Map<String, String> query() {
            return decodePairs(rawQuery);
        }

        Map<String, String> form() {
            return decodePairs(body);
        }

        private static Map<String, String> decodePairs(String encoded) {
            Map<String, String> pairs = new LinkedHashMap<>();
            if (encoded.isEmpty()) {
                return pairs;
            }
            for (String pair : PAIR_SEPARATOR.split(encoded, -1)) {
                int eq = pair.indexOf('=');
                pairs.put(decode(pair.substring(0, eq)), decode(pair.substring(eq + 1)));
            }
            return pairs;
        }

        private static String decode(String text) {
            return URLDecoder.decode(text, StandardCharsets.UTF_8);
        }
    }

    /** Answers one request. */
    @FunctionalInterface
    interface Handler {

        void handle(HttpExchange exchange, Request request) throws IOException;
    }

    private final HttpServer server;

    private final List<Request> requests = new CopyOnWriteArrayList<>();

    LoopbackServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    LoopbackServer on(String path, Handler handler) {
        server.createContext(path, exchange -> {
            try (exchange) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String rawQuery = Optional.ofNullable(exchange.getRequestURI().getRawQuery()).orElse("");
                Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getRawPath(),
                        rawQuery, Map.copyOf(exchange.getRequestHeaders()), body);
                requests.add(request);
                handler.handle(exchange, request);
            }
        });
        return this;
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    List<Request> requests(String path) {
        return requests.stream().filter(r -> r.path().equals(path)).toList();
    }

    Request lastRequest(String path) {
        return requests(path).getLast();
    }

    static Handler json(String body) {
        return (exchange, request) -> respond(exchange, 200, "application/json", body);
    }

    static Handler status(int status) {
        return (exchange, request) -> respond(exchange, status, "text/plain", "status " + status);
    }

    static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
