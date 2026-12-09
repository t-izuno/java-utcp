package io.nncdevel.utcp.security;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A loopback HTTP server on an ephemeral port that records every request and answers from per-path handlers. */
public final class RecordingServer implements AutoCloseable {

    /** A recorded request. */
    public record Recorded(String method, URI uri, Headers headers, String body) {
    }

    /** Produces the response of one path. */
    @FunctionalInterface
    public interface Handler {
        void handle(HttpExchange exchange, String body) throws IOException;
    }

    private final HttpServer server;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    private final List<Recorded> requests = new CopyOnWriteArrayList<>();

    private final Map<String, Handler> handlers = new ConcurrentHashMap<>();

    public RecordingServer() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::dispatch);
        server.setExecutor(executor);
        server.start();
    }

    public RecordingServer on(String path, Handler handler) {
        handlers.put(path, handler);
        return this;
    }

    public URI url(String pathAndQuery) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + pathAndQuery);
    }

    public List<Recorded> requests() {
        return List.copyOf(requests);
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Headers copy = new Headers();
            copy.putAll(exchange.getRequestHeaders());
            requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI(), copy, body));
            Handler handler = handlers.get(exchange.getRequestURI().getPath());
            if (handler == null) {
                respond(exchange, 404, "not found");
            } else {
                handler.handle(exchange, body);
            }
        }
    }

    public static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = exchange.getRequestMethod().equals("HEAD") ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    public static Handler redirect(int status, String location) {
        return (exchange, body) -> {
            exchange.getResponseHeaders().add("Location", location);
            respond(exchange, status, "moved");
        };
    }

    public static Handler ok(String responseBody) {
        return (exchange, body) -> respond(exchange, 200, responseBody);
    }

    @Override
    public void close() {
        server.stop(0);
        executor.close();
    }
}
