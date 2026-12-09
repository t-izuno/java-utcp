package io.nncdevel.utcp.examples.agent;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A fake Ollama {@code /api/chat} endpoint on loopback that answers with scripted assistant messages, in order, and
 * then with {@link #FINAL_ANSWER} for every further request. It records the parsed request bodies.
 */
public final class ScriptedOllamaServer implements AutoCloseable {

    /** The answer given once the script is used up. */
    static final String FINAL_ANSWER = "Done.";

    private static final JsonCodec JSON = JacksonJsonCodec.create();

    private final HttpServer server;
    private final ConcurrentLinkedQueue<Response> script;
    private final Response afterScript;
    private final CopyOnWriteArrayList<Map<String, Object>> requests = new CopyOnWriteArrayList<>();

    private ScriptedOllamaServer(List<Response> script, Response afterScript) {
        this.script = new ConcurrentLinkedQueue<>(script);
        this.afterScript = afterScript;
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/api/chat", this::handle);
        server.start();
    }

    /**
     * Starts a server that answers with the given assistant messages, then with {@link #FINAL_ANSWER}.
     *
     * @param messages the JSON of each assistant message, such as {@link #toolCall} or {@link #answer}
     * @return the started server
     */
    public static ScriptedOllamaServer replyingWith(String... messages) {
        List<Response> script = List.of(messages).stream().map(ScriptedOllamaServer::chatResponse).toList();
        return new ScriptedOllamaServer(script, chatResponse(answer(FINAL_ANSWER)));
    }

    /**
     * Starts a server that asks for the same tool call on every request, so the model never answers.
     *
     * @param message the JSON of the assistant message
     * @return the started server
     */
    static ScriptedOllamaServer alwaysReplyingWith(String message) {
        return new ScriptedOllamaServer(List.of(), chatResponse(message));
    }

    /**
     * Starts a server that answers every request with the given status and raw body.
     *
     * @param status the HTTP status
     * @param body the response body
     * @return the started server
     */
    static ScriptedOllamaServer respondingRaw(int status, String body) {
        return new ScriptedOllamaServer(List.of(), new Response(status, body));
    }

    /**
     * Returns an assistant message that calls one tool.
     *
     * @param tool the tool name
     * @param argumentsJson the JSON of the arguments value, usually an object
     * @return the JSON of the message
     */
    public static String toolCall(String tool, String argumentsJson) {
        return "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"id\":\"call_1\",\"function\":{\"index\":0,"
                + "\"name\":" + JSON.writeJson(tool) + ",\"arguments\":" + argumentsJson + "}}]}";
    }

    /**
     * Returns an assistant message that answers without tool calls.
     *
     * @param text the answer
     * @return the JSON of the message
     */
    public static String answer(String text) {
        return "{\"role\":\"assistant\",\"content\":" + JSON.writeJson(text) + "}";
    }

    /**
     * Returns the base URL of the server.
     *
     * @return the URL, without a trailing slash
     */
    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /**
     * Returns the parsed bodies of the requests received so far.
     *
     * @return the request bodies, in arrival order
     */
    public List<Map<String, Object>> requests() {
        return List.copyOf(requests);
    }

    /**
     * Returns the objects of a list field of a request, such as its {@code messages} or {@code tools}.
     *
     * @param request the index of the request
     * @param field the name of the list field
     * @return the objects, in order
     */
    public List<Map<String, Object>> objects(int request, String field) {
        List<?> list = (List<?>) requests.get(request).get(field);
        return list.stream().map(ScriptedOllamaServer::object).toList();
    }

    /**
     * Returns the last message of the last request, which answers the tool calls of the previous reply.
     *
     * @return the message
     */
    public Map<String, Object> lastMessage() {
        List<Map<String, Object>> messages = objects(requests.size() - 1, "messages");
        return messages.get(messages.size() - 1);
    }

    /**
     * Returns a JSON object value with string keys.
     *
     * @param value a map parsed from JSON
     * @return the same content, typed
     */
    static Map<String, Object> object(Object value) {
        return JSON.parseJsonObject(JSON.writeJson(value));
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static Response chatResponse(String message) {
        return new Response(200, "{\"model\":\"scripted\",\"message\":" + message + ",\"done\":true}");
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(JSON.parseJsonObject(body));
            Response next = script.poll();
            if (next == null) {
                next = afterScript;
            }
            byte[] bytes = next.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(next.status(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private record Response(int status, String body) {
    }
}
