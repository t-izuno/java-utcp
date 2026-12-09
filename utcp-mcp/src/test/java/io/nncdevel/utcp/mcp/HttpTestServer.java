package io.nncdevel.utcp.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A minimal MCP server over the streamable HTTP transport (JSON responses only) and an OAuth2 token endpoint, on the
 * loopback interface.
 *
 * <p>
 * Paths: {@code /mcp} serves MCP with one tool, {@code whoami}, which returns the request's {@code Authorization}
 * header; {@code /redirect} answers 302 to {@code /target}, which records hits; {@code /token} issues {@code token-1},
 * {@code token-2}, ...; {@code /token-redirect} answers 302 to {@code /token}; {@code /token-bad} issues a token with a
 * space in it; {@code /token-uncached} issues tokens that expire at once, so every call fetches one, until
 * {@link #dropTokenRequests()} makes it close the connection without an answer, or {@link #rejectTokenRequests()} makes
 * it answer {@code 500}. {@code /mcp-faulty} serves MCP like {@code /mcp} and also lists {@code rejected}, which
 * answers with a JSON-RPC error with a code, {@code uncoded}, which answers with one without a code, and
 * {@code dropped}, which closes the connection without an answer, and {@code dropped_together}, which does the same
 * once two of its calls are waiting. Requests are served concurrently.
 */
final class HttpTestServer implements AutoCloseable {

    private static final int OK = 200;

    private static final int ACCEPTED = 202;

    private static final int FOUND = 302;

    private static final int METHOD_NOT_ALLOWED = 405;

    private static final int SERVER_ERROR = 500;

    private static final String FAULTY_PATH = "/mcp-faulty";

    /** The tools only {@code /mcp-faulty} lists, and their descriptions. */
    private static final Map<String, String> FAULTY_TOOLS = Map.of("rejected", "Answers with a JSON-RPC error",
            "uncoded", "Answers with a JSON-RPC error without a code", "dropped", "Closes the connection",
            "dropped_together", "Closes the connection once two calls wait");

    private final JsonCodec codec = JacksonJsonCodec.create();

    private final HttpServer server;

    private final AtomicInteger tokensIssued = new AtomicInteger();

    private final AtomicInteger targetHits = new AtomicInteger();

    private final AtomicInteger initializations = new AtomicInteger();

    private final List<String> authorizations = new CopyOnWriteArrayList<>();

    private final AtomicBoolean droppingTokenRequests = new AtomicBoolean();

    private final AtomicBoolean rejectingTokenRequests = new AtomicBoolean();

    private final CountDownLatch droppedTogether = new CountDownLatch(2);

    /**
     * Starts the server on an ephemeral loopback port.
     *
     * @throws IOException if the server cannot be started
     */
    HttpTestServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/mcp", this::mcp);
        server.createContext(FAULTY_PATH, this::mcp);
        server.createContext("/redirect", exchange -> redirect(exchange, "/target"));
        server.createContext("/target", exchange -> {
            targetHits.incrementAndGet();
            respond(exchange, OK, "{}");
        });
        server.createContext("/token", exchange -> respond(exchange, OK, "{\"access_token\": \"token-"
                + tokensIssued.incrementAndGet() + "\", \"expires_in\": 3600}"));
        server.createContext("/token-redirect", exchange -> redirect(exchange, "/token"));
        server.createContext("/token-bad", exchange -> respond(exchange, OK, "{\"access_token\": \"bad token\"}"));
        server.createContext("/token-uncached", this::uncachedToken);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
    }

    /**
     * Returns the URL of a path.
     *
     * @param path the path, starting with {@code /}
     * @return the URL on 127.0.0.1
     */
    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    /** Returns the number of tokens issued. */
    int tokensIssued() {
        return tokensIssued.get();
    }

    /** Returns the number of MCP sessions initialized. */
    int initializations() {
        return initializations.get();
    }

    /** Returns the number of requests that reached {@code /target}. */
    int targetHits() {
        return targetHits.get();
    }

    /** Returns the {@code Authorization} headers of the MCP requests received, {@code none} when absent. */
    List<String> authorizations() {
        return List.copyOf(authorizations);
    }

    /** Makes {@code /token-uncached} close every later connection without an answer, which fails the request. */
    void dropTokenRequests() {
        droppingTokenRequests.set(true);
    }

    /** Makes {@code /token-uncached} answer every later request with {@code 500}. */
    void rejectTokenRequests() {
        rejectingTokenRequests.set(true);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void mcp(HttpExchange exchange) throws IOException {
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        authorizations.add(authorization == null ? "none" : authorization);
        switch (exchange.getRequestMethod()) {
            case "POST" -> post(exchange, authorization);
            case "DELETE" -> respond(exchange, OK, "");
            default -> respond(exchange, METHOD_NOT_ALLOWED, "");
        }
    }

    private void post(HttpExchange exchange, String authorization) throws IOException {
        Map<String, Object> message;
        try (InputStream body = exchange.getRequestBody()) {
            message = codec.parseJsonObject(new String(body.readAllBytes(), StandardCharsets.UTF_8));
        }
        Object id = message.get("id");
        if (id == null) {
            respond(exchange, ACCEPTED, "");
            return;
        }
        String toolName = String.valueOf(((Map<?, ?>) message.getOrDefault("params", Map.of())).get("name"));
        if ("tools/call".equals(message.get("method")) && FAULTY_TOOLS.containsKey(toolName)) {
            faultyCall(exchange, id, toolName);
            return;
        }
        Object result = switch (String.valueOf(message.get("method"))) {
            case "initialize" -> {
                initializations.incrementAndGet();
                Map<?, ?> params = (Map<?, ?>) message.get("params");
                exchange.getResponseHeaders().add("Mcp-Session-Id", "session-1");
                yield Map.of("protocolVersion", params.get("protocolVersion"), "capabilities", Map.of("tools", Map
                        .of()), "serverInfo", Map.of("name", "http-test-server", "version", "1.0.0"));
            }
            case "tools/list" -> Map.of("tools", tools(exchange.getHttpContext().getPath()));
            case "tools/call" -> Map.of("content", List.of(Map.of("type", "text", "text", authorization == null
                    ? "none"
                    : authorization)));
            default -> null;
        };
        Map<String, Object> response = result == null
                ? Map.of("jsonrpc", "2.0", "id", id, "error", Map.of("code", -32601, "message", "Method not found"))
                : Map.of("jsonrpc", "2.0", "id", id, "result", result);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        respond(exchange, OK, codec.writeJson(response));
    }

    private static List<Map<String, Object>> tools(String path) {
        List<Map<String, Object>> tools = new ArrayList<>();
        tools.add(tool("whoami", "Returns the Authorization header"));
        if (FAULTY_PATH.equals(path)) {
            FAULTY_TOOLS.forEach((name, description) -> tools.add(tool(name, description)));
        }
        return tools;
    }

    private static Map<String, Object> tool(String name, String description) {
        return Map.of("name", name, "description", description, "inputSchema", Map.of("type", "object"));
    }

    private void faultyCall(HttpExchange exchange, Object id, String toolName) throws IOException {
        Map<String, Object> error = switch (toolName) {
            case "rejected" -> Map.of("code", -32602, "message", "Bad arguments");
            case "uncoded" -> Map.of("message", "No code");
            default -> null;
        };
        if ("dropped_together".equals(toolName)) {
            awaitTheOtherDroppedCall();
        }
        if (error == null) {
            exchange.close();
            return;
        }
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        respond(exchange, OK, codec.writeJson(Map.of("jsonrpc", "2.0", "id", id, "error", error)));
    }

    private void awaitTheOtherDroppedCall() {
        droppedTogether.countDown();
        try {
            droppedTogether.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void uncachedToken(HttpExchange exchange) throws IOException {
        if (droppingTokenRequests.get()) {
            exchange.close();
            return;
        }
        if (rejectingTokenRequests.get()) {
            respond(exchange, SERVER_ERROR, "{\"error\": \"server_error\"}");
            return;
        }
        respond(exchange, OK,
                "{\"access_token\": \"token-" + tokensIssued.incrementAndGet() + "\", \"expires_in\": 0}");
    }

    private static void redirect(HttpExchange exchange, String path) throws IOException {
        exchange.getResponseHeaders().add("Location", path);
        respond(exchange, FOUND, "");
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (exchange.getResponseHeaders().getFirst("Content-Type") == null && !body.isEmpty()) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }
}
