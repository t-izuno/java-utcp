package io.nncdevel.utcp.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * A JDK HTTP server bound to the loopback address on a free port, shared by the unit and integration tests. It records
 * every request and answers with the handler registered for the path.
 */
public final class LoopbackServer implements AutoCloseable {

    private static final Pattern PAIR_SEPARATOR = Pattern.compile("&");

    /**
     * A recorded request.
     *
     * @param method the request method
     * @param path the raw path
     * @param rawQuery the raw query, empty when the URL had none
     * @param headers the request headers
     * @param body the request body decoded as UTF-8
     */
    public record Request(String method, String path, String rawQuery, Map<String, List<String>> headers, String body) {

        /** Returns the first value of a header, compared without case. */
        public Optional<String> header(String name) {
            return headers.entrySet()
                    .stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().getFirst())
                    .findFirst();
        }

        /** Returns the decoded query parameters. */
        public Map<String, String> query() {
            return decodePairs(rawQuery);
        }

        /** Returns the decoded form fields of the body. */
        public Map<String, String> form() {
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
    public interface Handler {

        /** Writes the response. */
        void handle(HttpExchange exchange, Request request) throws IOException;
    }

    private final HttpServer server;

    private final List<Request> requests = new CopyOnWriteArrayList<>();

    /** Starts the server. */
    public LoopbackServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    /** Answers requests whose path starts with {@code path}. */
    public LoopbackServer on(String path, Handler handler) {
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

    /** Returns the URL of a path on this server. */
    public String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    /** Returns every recorded request. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** Returns the recorded requests of one path. */
    public List<Request> requests(String path) {
        return requests.stream().filter(r -> r.path().equals(path)).toList();
    }

    /** Returns the last recorded request. */
    public Request lastRequest() {
        return requests.getLast();
    }

    /** Returns the last recorded request of one path. */
    public Request lastRequest(String path) {
        return requests(path).getLast();
    }

    /** Answers with status 200 and a JSON body. */
    public static Handler json(String body) {
        return (exchange, request) -> respond(exchange, 200, "application/json", body);
    }

    /** Answers with a status and the text {@code status <code>}. */
    public static Handler status(int status) {
        return (exchange, request) -> respond(exchange, status, "text/plain", "status " + status);
    }

    /** Answers with a redirect status and a {@code Location} header. */
    public static Handler redirect(int status, String location) {
        return (exchange, request) -> {
            exchange.getResponseHeaders().set("Location", location);
            respond(exchange, status, "text/plain", "moved");
        };
    }

    /** Answers the n-th request with the n-th status, the last status after that, and the same JSON body. */
    public static Handler statusesInTurn(String body, int... statuses) {
        AtomicInteger calls = new AtomicInteger();
        return (exchange, request) -> respond(exchange, statuses[Math.min(calls.getAndIncrement(), statuses.length
                - 1)], "application/json", body);
    }

    /** Answers with {@code granted} when the request carries the authorization, and with status 401 otherwise. */
    public static Handler requiringAuthorization(String authorization, Handler granted) {
        return (exchange, request) -> {
            if (request.header("Authorization").filter(authorization::equals).isPresent()) {
                granted.handle(exchange, request);
            } else {
                respond(exchange, 401, "text/plain", "denied");
            }
        };
    }

    /** Answers with status 200 and a body of {@code size} copies of {@code fill}, after {@code prefix}. */
    public static Handler sized(String contentType, String prefix, char fill, int size) {
        return (exchange, request) -> respond(exchange, 200, contentType, prefix + String.valueOf(fill).repeat(size
                - prefix.length()));
    }

    /** Answers with status 200 and a body encoded in {@code charset}. */
    public static Handler encoded(String contentType, String body, Charset charset) {
        return (exchange, request) -> respond(exchange, 200, contentType, body.getBytes(charset));
    }

    /** Writes a response; an empty body is sent without content, and a {@code null} type without the header. */
    public static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        respond(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int status, String contentType, byte[] bytes)
            throws IOException {
        if (contentType != null) {
            exchange.getResponseHeaders().set("Content-Type", contentType);
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
