package io.nncdevel.utcp.examples.agent;

import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.security.TrustBoundary;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Sends non-streaming requests to the {@code /api/chat} endpoint of an Ollama server.
 *
 * <p>
 * The request and response format follows the Ollama API documentation
 * (<a href="https://github.com/ollama/ollama/blob/main/docs/api.md">docs/api.md</a>, "Generate a chat completion"): the
 * request carries {@code model}, {@code messages}, {@code tools} and {@code "stream": false}, and the response carries
 * the assistant {@code message}, whose {@code tool_calls} hold {@code function.name} and {@code function.arguments} as
 * a JSON object.
 *
 * <p>
 * The server URL must pass the trust boundary of this library: {@code https}, or {@code http} to a loopback address
 * such as the default {@value #DEFAULT_BASE_URL}.
 */
public final class OllamaChat implements AutoCloseable {

    /** The base URL of an Ollama server on this machine with its default port. */
    public static final String DEFAULT_BASE_URL = "http://127.0.0.1:11434";

    /** How long a single chat request may take; thinking models can need minutes on a laptop. */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);

    private static final String CHAT_PATH = "/api/chat";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final int STATUS_OK = 200;
    private static final int MAX_ERROR_TEXT = 300;
    /** The largest response body accepted; an assistant message with tool calls is a few kilobytes. */
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;

    private final URI chatUri;
    private final String model;
    private final JsonCodec json;
    private final Duration timeout;
    private final HttpClient http;

    /**
     * Creates a chat client for one model.
     *
     * @param baseUrl the base URL of the Ollama server, without a trailing slash, such as {@value #DEFAULT_BASE_URL}
     * @param model the model name, such as {@code qwen3:14b}; the model must support tool calling
     * @param json the codec that writes the requests and parses the responses
     * @param timeout how long a single chat request may take
     * @throws io.nncdevel.utcp.exception.UtcpSecurityException if the URL is neither {@code https} nor {@code http} to
     *     a loopback address
     */
    public OllamaChat(String baseUrl, String model, JsonCodec json, Duration timeout) {
        this.chatUri = TrustBoundary.requireAllowedUrl(baseUrl + CHAT_PATH, TrustBoundary.Transport.HTTP,
                "Ollama chat");
        this.model = Objects.requireNonNull(model, "model");
        this.json = Objects.requireNonNull(json, "json");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        // Ollama does not redirect; refusing redirects keeps the request on the checked URL.
        this.http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(
                CONNECT_TIMEOUT).build();
    }

    /**
     * Returns the model this client talks to.
     *
     * @return the model name
     */
    public String model() {
        return model;
    }

    /**
     * Sends the conversation so far and returns the next assistant message.
     *
     * @param messages the messages of the conversation, each with {@code role} and {@code content}, and for tool
     *     results {@code tool_name}
     * @param tools the tool definitions offered to the model, in the Ollama format; may be empty
     * @return the assistant message of the response, with {@code role}, {@code content}, and optionally
     * {@code thinking} and {@code tool_calls}
     * @throws IllegalStateException if the server answers with a status other than 200, without a message, or with a
     *     body larger than 4 MiB
     * @throws UncheckedIOException if the server cannot be reached
     */
    public Map<String, Object> send(List<Map<String, Object>> messages, List<Map<String, Object>> tools) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", model);
        request.put("messages", messages);
        request.put("tools", tools);
        request.put("stream", false);
        HttpRequest httpRequest = HttpRequest.newBuilder(chatUri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeJson(request), StandardCharsets.UTF_8))
                .build();
        ChatResponse response = exchange(httpRequest);
        if (response.status() != STATUS_OK) {
            throw new IllegalStateException("Ollama answered " + response.status() + " for model '" + model + "': "
                    + excerpt(response.body()));
        }
        Map<String, Object> body = json.parseJsonObject(response.body());
        if (!(body.get("message") instanceof Map<?, ?> message)) {
            throw new IllegalStateException("Ollama answered without a message: " + excerpt(response.body()));
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        message.forEach((key, value) -> copy.put(String.valueOf(key), value));
        return copy;
    }

    private ChatResponse exchange(HttpRequest request) {
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot reach Ollama at " + chatUri + "; is 'ollama serve' running?", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Ollama");
        }
        // BodyHandlers.ofString has no size limit; reading one byte past the cap tells a full body from a cut one.
        try (InputStream body = response.body()) {
            byte[] bytes = body.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new IllegalStateException("Ollama answered with more than " + MAX_RESPONSE_BYTES + " bytes");
            }
            return new ChatResponse(response.statusCode(), new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the response of Ollama at " + chatUri, e);
        }
    }

    private record ChatResponse(int status, String body) {
    }

    private static String excerpt(String text) {
        if (text.length() <= MAX_ERROR_TEXT) {
            return text;
        }
        return text.substring(0, MAX_ERROR_TEXT) + "...";
    }

    @Override
    public void close() {
        http.close();
    }
}
