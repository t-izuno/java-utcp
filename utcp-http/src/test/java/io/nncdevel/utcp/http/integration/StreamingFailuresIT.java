package io.nncdevel.utcp.http.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.http.LoopbackServer;
import io.nncdevel.utcp.http.RawServer;
import java.io.IOException;
import java.io.InterruptedIOException;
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
 * Checks what a user sees when an {@code sse} or {@code streamable_http} tool fails: error statuses, a response of the
 * wrong type, a dropped event stream with and without reconnection, and a server that does not answer in time.
 */
class StreamingFailuresIT {

    private static final long WAIT_SECONDS = 10;

    @TempDir
    Path rootDir;

    private LoopbackServer server;

    /** Holds back the answer of a slow server until the test ends. */
    private final CountDownLatch testEnded = new CountDownLatch(1);

    @BeforeEach
    void startServer() throws IOException {
        server = new LoopbackServer();
    }

    @AfterEach
    void stopServer() {
        testEnded.countDown();
        server.close();
    }

    @Test
    void reportsErrorStatusOfEventStream() {
        serveManual(server.url("/events"), server.url("/export"));
        server.on("/events", LoopbackServer.status(503));

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("jobs.watch_job", Map.of())).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("failed with status 503");
        }
    }

    @Test
    void refusesResponseThatIsNotAnEventStream() {
        serveManual(server.url("/events"), server.url("/export"));
        server.on("/events", LoopbackServer.json("{\"step\":\"started\"}"));

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("jobs.watch_job", Map.of())).isInstanceOf(UtcpException.class)
                    .hasMessageContaining("expected a text/event-stream response but got 'application/json'");
        }
        assertThat(server.requests("/events")).hasSize(1);
    }

    @Test
    void reconnectsDroppedEventStreamWithLastEventId() throws IOException {
        try (RawServer events = new RawServer(RawServer.inTurn(connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("retry: 5\nid: 7\nevent: progress\ndata: {\"step\":1}\n\n");
        }, connection -> {
            connection.head(200, "text/event-stream");
            connection.chunk("event: progress\ndata: {\"step\":2}\n\n");
            connection.end();
        }))) {
            serveManual(events.url("/events"), server.url("/export"), true);

            try (UtcpClient client = createClient();
                    ToolStream stream = client.callToolStreaming("jobs.watch_job", Map.of("job", "j1"))) {
                assertThat(stream).toIterable().containsExactly(Map.of("step", 1), Map.of("step", 2));
            }
            List<Map<String, String>> requests = events.requests();
            assertThat(requests).hasSize(2);
            assertThat(requests.get(0)).doesNotContainKey("Last-Event-ID");
            assertThat(requests.get(1)).containsEntry("Last-Event-ID", "7");
        }
    }

    @Test
    void failsDroppedEventStreamWhenReconnectIsOff() throws IOException {
        try (RawServer events = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/event-stream");
            connection.chunk("event: progress\ndata: {\"step\":1}\n\n");
        })) {
            serveManual(events.url("/events"), server.url("/export"));

            try (UtcpClient client = createClient();
                    ToolStream stream = client.callToolStreaming("jobs.watch_job", Map.of())) {
                assertThat(stream.next()).isEqualTo(Map.of("step", 1));
                assertThatThrownBy(stream::hasNext).isInstanceOf(UtcpException.class).hasMessageContaining(
                        "SSE connection lost");
            }
            assertThat(events.requests()).hasSize(1);
        }
    }

    @Test
    void reportsErrorStatusOfStreamableHttp() {
        serveManual(server.url("/events"), server.url("/export"));
        server.on("/export", (exchange, request) -> LoopbackServer.respond(exchange, 500, "text/plain",
                "export broke"));

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("jobs.export_rows", Map.of("filter", Map.of())))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("failed with status 500")
                    .hasMessageContaining(
                            "export broke");
        }
    }

    @Test
    void timesOutStreamableHttpServerThatDoesNotAnswer() {
        serveManual(server.url("/events"), server.url("/export"));
        server.on("/export", (exchange, request) -> {
            awaitTestEnd();
            LoopbackServer.respond(exchange, 200, "application/json", "{\"late\":true}");
        });

        try (UtcpClient client = createClient()) {
            assertThatThrownBy(() -> client.callTool("jobs.export_rows", Map.of("filter", Map.of())))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("Call of tool 'jobs.export_rows' failed")
                    .hasMessageContaining("timed out");
        }
    }

    private UtcpClient createClient() {
        return Utcp.createClient(rootDir, Map.of("manual_call_templates", List.of(Map.of("name", "jobs",
                "call_template_type", "http", "url", server.url("/utcp"), "allowed_communication_protocols", List.of(
                        "sse", "streamable_http")))));
    }

    private void serveManual(String eventsUrl, String exportUrl) {
        serveManual(eventsUrl, exportUrl, false);
    }

    private void serveManual(String eventsUrl, String exportUrl, boolean reconnect) {
        String manual = """
                {
                  "tools": [
                    {
                      "name": "watch_job",
                      "description": "Watch the progress of a job",
                      "tool_call_template": {
                        "name": "jobs",
                        "call_template_type": "sse",
                        "url": "%s",
                        "event_type": "progress",
                        "reconnect": %s,
                        "retry_timeout": 60000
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
                        "body_field": "filter",
                        "timeout": 300
                      }
                    }
                  ]
                }
                """.formatted(eventsUrl, reconnect, exportUrl);
        server.on("/utcp", LoopbackServer.json(manual));
    }

    private void awaitTestEnd() throws IOException {
        try {
            if (!testEnded.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IOException("The test did not end in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while holding back the answer");
        }
    }
}
