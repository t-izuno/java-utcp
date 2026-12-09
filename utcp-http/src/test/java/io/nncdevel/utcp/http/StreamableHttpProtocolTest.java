package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StreamableHttpProtocolTest {

    private final UtcpRegistry registry = TestSupport.registry();

    private final StreamableHttpCommunicationProtocol protocol = new StreamableHttpCommunicationProtocol(registry);

    private CallTemplate template(String url, Map<String, Object> extra) {
        Map<String, Object> map = new LinkedHashMap<>(extra);
        map.put("name", "data");
        map.put("call_template_type", "streamable_http");
        map.put("url", url);
        return TestSupport.template(registry, map);
    }

    private Object call(CallTemplate template, Map<String, ?> args) {
        return protocol.callTool(TestSupport.client(), "data.tool", args, template);
    }

    @Test
    void ndjsonIsDeliveredLineByLine() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("{\"row\":1}\n\n{\"row\"");
            connection.chunk(":2}\nnot json\n");
            connection.end();
        })) {
            CallTemplate template = template(server.url("/export/{table}"), Map.of("http_method", "POST",
                    "content_type", "application/json", "body_field", "filters"));

            Object result = call(template, Map.of("table", "users", "filters", Map.of("active", true)));

            assertThat(result).isEqualTo(List.of(Map.of("row", 1), Map.of("row", 2), "not json"));
            Map<String, String> request = server.requests().getFirst();
            assertThat(request.get(":request")).startsWith("POST /export/users ");
            assertThat(request.get(":body")).isEqualTo("{\"active\":true}");
        }
    }

    @Test
    void jsonIsDeliveredAsOneValue() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, index == 0 ? "application/json" : "application/json; charset=utf-8");
            connection.chunk(index == 0 ? "{\"big\":" : "{broken");
            if (index == 0) {
                connection.chunk("[1,2]}");
            }
            connection.end();
        })) {
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo(Map.of("big", List.of(1, 2)));
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo("{broken");
        }
    }

    @Test
    void binaryIsDeliveredInChunksOfAtMostTheChunkSize() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, index == 0 ? "application/octet-stream" : "text/csv");
            connection.chunk("abcdefghij");
            connection.end();
        })) {
            CallTemplate template = template(server.url("/f"), Map.of("chunk_size", 4));
            List<byte[]> chunks = new ArrayList<>();
            try (ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(),
                    template)) {
                stream.forEachRemaining(chunk -> chunks.add((byte[]) chunk));
            }

            assertThat(chunks).allSatisfy(chunk -> assertThat(chunk.length).isBetween(1, 4));
            assertThat(String.join("", chunks.stream().map(c -> new String(c, StandardCharsets.UTF_8)).toList()))
                    .isEqualTo("abcdefghij");
            // Any other content type is binary as well, and callTool joins the chunks.
            assertThat((byte[]) call(template, Map.of())).asString(StandardCharsets.UTF_8).isEqualTo("abcdefghij");
        }
    }

    @Test
    void errorStatusFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(404, "text/plain");
            connection.chunk("no such file");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/f"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("404").hasMessageContaining("no such file");
        }
    }

    @Test
    void droppedConnectionFailsWhileIterating() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, index == 0 ? "application/x-ndjson" : "application/octet-stream");
            connection.chunk("1\n");
        })) {
            assertThatThrownBy(() -> call(template(server.url("/f"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("NDJSON");
            assertThatThrownBy(() -> call(template(server.url("/f"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("response stream");
        }
    }

    @Test
    void unreachableServerFails() throws Exception {
        String url;
        try (RawServer closed = new RawServer((index, headers, connection) -> {
        })) {
            url = closed.url("/f");
        }
        CallTemplate template = template(url, Map.of());

        assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class);
    }

    @Test
    void closingEarlyReleasesTheConnection() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("1\n2\n");
        })) {
            ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(), template(server
                    .url("/f"), Map.of()));
            assertThat(stream.next()).isEqualTo(1);
            stream.close();

            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void otherTemplateTypesAreRejected() {
        CallTemplate http = TestSupport.template(registry, Map.of("call_template_type", "http", "url", "https://x"));

        assertThatThrownBy(() -> call(http, Map.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> protocol.registerManual(TestSupport.client(), http)).isInstanceOf(
                IllegalArgumentException.class);
    }
}
