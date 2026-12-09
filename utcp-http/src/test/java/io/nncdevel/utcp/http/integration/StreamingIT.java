package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.http.LoopbackServer;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Calls {@code sse} and {@code streamable_http} tools of a manual served over HTTP and checks that results arrive while
 * the server is still sending.
 */
class StreamingIT {

    private static final long WAIT_SECONDS = 10;

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    /** Opened by the test after it has received the first result; the server sends the rest only then. */
    private final CountDownLatch firstResultReceived = new CountDownLatch(1);

    @BeforeEach
    void startServer() throws IOException {
        server = new LoopbackServer();
        server.on("/utcp", (exchange, request) -> LoopbackServer.respond(exchange, 200, "application/json",
                streamingManual()));
    }

    @AfterEach
    void stopServer() {
        firstResultReceived.countDown();
        server.close();
    }

    @Test
    void streamsServerSentEventsAsTheyArrive() {
        server.on("/events", (exchange, request) -> sendInTwoParts(exchange, "text/event-stream",
                "event: progress\ndata: {\"step\":\"started\"}\n\n",
                "event: log\ndata: not json\n\nevent: progress\ndata: {\"step\":\"done\"}\n\n"));

        try (UtcpClient client = createClient();
                ToolStream stream = client.callToolStreaming("jobs.watch_job", Map.of("job", "j1"))) {
            assertThat(stream.next()).isEqualTo(Map.of("step", "started"));
            firstResultReceived.countDown();
            assertThat(stream).toIterable().containsExactly(Map.of("step", "done"));
        }
        LoopbackServer.Request request = server.lastRequest("/events");
        assertThat(request.header("Accept")).contains("text/event-stream");
        assertThat(request.query()).containsEntry("job", "j1");
    }

    @Test
    void collectsServerSentEventsForNonStreamingCall() {
        firstResultReceived.countDown();
        server.on("/events", (exchange, request) -> sendInTwoParts(exchange, "text/event-stream",
                "event: progress\ndata: {\"step\":\"started\"}\n\n", "event: progress\ndata: last\n\n"));

        try (UtcpClient client = createClient()) {
            assertThat(client.callTool("jobs.watch_job", Map.of("job", "j2"))).isEqualTo(List.of(Map.of("step",
                    "started"), "last"));
        }
    }

    @Test
    void streamsNdjsonLinesAsTheyArrive() {
        server.on("/export", (exchange, request) -> sendInTwoParts(exchange, "application/x-ndjson",
                "{\"row\":\"first\"}\n", "\n{\"row\":\"second\"}\nplain text\n"));

        try (UtcpClient client = createClient();
                ToolStream stream = client.callToolStreaming("jobs.export_rows", Map.of("filter", Map.of("year",
                        "2026")))) {
            assertThat(stream.next()).isEqualTo(Map.of("row", "first"));
            firstResultReceived.countDown();
            assertThat(stream).toIterable().containsExactly(Map.of("row", "second"), "plain text");
        }
        LoopbackServer.Request request = server.lastRequest("/export");
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.body()).isEqualTo("{\"year\":\"2026\"}");
    }

    @Test
    void returnsBinaryChunksOfStreamableHttpTool() {
        firstResultReceived.countDown();
        server.on("/export", (exchange, request) -> sendInTwoParts(exchange, "application/octet-stream", "abc",
                "def"));

        try (UtcpClient client = createClient()) {
            Object result = client.callTool("jobs.export_rows", Map.of("filter", Map.of()));

            assertThat(result).isInstanceOf(byte[].class);
            assertThat(new String((byte[]) result, StandardCharsets.UTF_8)).isEqualTo("abcdef");
        }
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name", "jobs",
                "call_template_type", "http", "url", server.url("/utcp"), "allowed_communication_protocols", List.of(
                        "http", "sse", "streamable_http")))));
    }

    private void sendInTwoParts(HttpExchange exchange, String contentType, String first, String rest)
            throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(200, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(first.getBytes(StandardCharsets.UTF_8));
            out.flush();
            awaitFirstResult();
            out.write(rest.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void awaitFirstResult() throws IOException {
        try {
            if (!firstResultReceived.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("The client did not receive the first result in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for the client");
        }
    }

    private String streamingManual() {
        return """
                {
                  "tools": [
                    {
                      "name": "watch_job",
                      "description": "Watch the progress of a job",
                      "inputs": {"type": "object", "properties": {"job": {"type": "string"}}},
                      "tool_call_template": {
                        "name": "jobs",
                        "call_template_type": "sse",
                        "url": "%s",
                        "event_type": "progress",
                        "reconnect": false
                      }
                    },
                    {
                      "name": "export_rows",
                      "description": "Export rows as a stream",
                      "inputs": {"type": "object", "properties": {"filter": {"type": "object"}}},
                      "tool_call_template": {
                        "name": "jobs",
                        "call_template_type": "streamable_http",
                        "http_method": "POST",
                        "url": "%s",
                        "content_type": "application/json",
                        "body_field": "filter"
                      }
                    }
                  ]
                }
                """.formatted(server.url("/events"), server.url("/export"));
    }
}
