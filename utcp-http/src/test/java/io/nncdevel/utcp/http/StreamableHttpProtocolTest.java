package io.nncdevel.utcp.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class StreamableHttpProtocolTest {

    /** Half of the 16 MiB limit: two lines of this length fill it exactly. */
    private static final int HALF_LIMIT = HttpResponses.MAX_BODY_SIZE / 2;

    /** A chunk size large enough to read 16 MiB in few chunks. */
    private static final int BIG_CHUNK = 1024 * 1024;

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
    void binaryStreamAnswersHasNextRepeatedlyAtItsEnd() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
            connection.chunk("ab");
            connection.end();
        });
                ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(), template(
                        server.url("/x"), Map.of()))) {
            List<Object> chunks = new ArrayList<>();
            assertThat(stream.hasNext()).isTrue();
            stream.forEachRemaining(chunks::add);

            assertThat(chunks).isNotEmpty();
            assertThat(stream.hasNext()).isFalse();
            assertThat(stream.hasNext()).isFalse();
        }
    }

    @Test
    void interruptedCallFailsAndKeepsTheInterrupt() {
        UtcpRegistry fakeRegistry = TestSupport.registry(FakeHttpClient.interrupting().factory());
        CallTemplate template = TestSupport.template(fakeRegistry, Map.of("name", "data", "call_template_type",
                "streamable_http", "url", "https://api.example.com/x"));
        StreamableHttpCommunicationProtocol fakeProtocol = new StreamableHttpCommunicationProtocol(fakeRegistry);

        assertThatThrownBy(() -> fakeProtocol.callTool(TestSupport.client(), "data.tool", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessage("Call of tool 'data.tool' was interrupted");
        assertThat(Thread.interrupted()).isTrue();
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
    void jsonSentInSeveralChunksIsDeliveredAsOneValue() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json");
            connection.chunk("{\"big\":");
            connection.chunk("[1,2]}");
            connection.end();
        })) {
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo(Map.of("big", List.of(1, 2)));
        }
    }

    @Test
    void jsonBodyThatDoesNotParseIsDeliveredAsText() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json; charset=utf-8");
            connection.chunk("{broken");
            connection.end();
        })) {
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo("{broken");
        }
    }

    @Test
    void jsonBodyOfExactlySixteenMebibytesIsDelivered() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json");
            connection.chunk("[1]" + " ".repeat(HttpResponses.MAX_BODY_SIZE - 3));
            connection.end();
        })) {
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo(List.of(1));
        }
    }

    @Test
    void jsonBodyOneByteOverSixteenMebibytesFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json");
            connection.chunk("[1]" + " ".repeat(HttpResponses.MAX_BODY_SIZE - 2));
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/j"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("longer than 16777216 bytes");
        }
    }

    @Test
    void ndjsonLineOfExactlySixteenMebiCharactersIsDelivered() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("a".repeat(HttpResponses.MAX_BODY_SIZE) + "\r\n");
            connection.end();
        })) {
            List<?> values = (List<?>) call(template(server.url("/n"), Map.of()), Map.of());

            assertThat(values).singleElement().asString().hasSize(HttpResponses.MAX_BODY_SIZE);
        }
    }

    @Test
    void ndjsonLineOneCharacterOverSixteenMebiCharactersFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("a".repeat(HttpResponses.MAX_BODY_SIZE + 1) + "\n");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/n"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("An NDJSON line is longer than 16777216 characters");
        }
    }

    @Test
    void ndjsonLinesEndAtLineFeedCarriageReturnOrBoth() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("1\r2\r\n3\n4");
            connection.end();
        })) {
            assertThat(call(template(server.url("/n"), Map.of()), Map.of())).isEqualTo(List.of(1, 2, 3, 4));
        }
    }

    @Test
    void ndjsonIsDecodedWithTheDeclaredCharset() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson; charset=ISO-8859-1");
            connection.chunk("\"caf\u00e9\"\n".getBytes(StandardCharsets.ISO_8859_1));
            connection.end();
        })) {
            assertThat(call(template(server.url("/n"), Map.of()), Map.of())).isEqualTo(List.of("caf\u00e9"));
        }
    }

    @Test
    void ndjsonInAnUnknownCharsetFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson; charset=no-such-charset");
            connection.chunk("1\n");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/n"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("which is not supported");
        }
    }

    @Test
    void jsonIsDecodedWithTheDeclaredCharset() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/json; charset=ISO-8859-1");
            connection.chunk("[\"caf\u00e9\"]".getBytes(StandardCharsets.ISO_8859_1));
            connection.end();
        })) {
            assertThat(call(template(server.url("/j"), Map.of()), Map.of())).isEqualTo(List.of("caf\u00e9"));
        }
    }

    @Test
    void ndjsonLinesOfExactlySixteenMebiCharactersInTotalAreCollected() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("a".repeat(HALF_LIMIT) + "\n" + "b".repeat(HALF_LIMIT) + "\n");
            connection.end();
        })) {
            List<?> values = (List<?>) call(template(server.url("/n"), Map.of()), Map.of());

            assertThat(values).hasSize(2);
        }
    }

    @Test
    void ndjsonLinesOneCharacterOverSixteenMebiCharactersInTotalFailTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("a".repeat(HALF_LIMIT) + "\n" + "b".repeat(HALF_LIMIT + 1) + "\n");
            connection.end();
        })) {
            assertThatThrownBy(() -> call(template(server.url("/n"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("longer than 16777216 characters in total");
        }
    }

    @Test
    void streamedNdjsonLinesMayExceedSixteenMebiCharactersInTotal() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("a".repeat(HALF_LIMIT) + "\n" + "b".repeat(HALF_LIMIT + 1) + "\n");
            connection.end();
        });
                ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(), template(
                        server.url("/n"), Map.of()))) {
            List<Object> values = new ArrayList<>();
            stream.forEachRemaining(values::add);

            assertThat(values).hasSize(2);
        }
    }

    @Test
    void binaryOfExactlySixteenMebibytesInTotalIsCollected() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
            connection.chunk(new byte[HttpResponses.MAX_BODY_SIZE]);
            connection.end();
        })) {
            Object result = call(template(server.url("/f"), Map.of("chunk_size", BIG_CHUNK)), Map.of());

            assertThat((byte[]) result).hasSize(HttpResponses.MAX_BODY_SIZE);
        }
    }

    @Test
    void binaryOneByteOverSixteenMebibytesInTotalFailsTheCall() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
            connection.chunk(new byte[HttpResponses.MAX_BODY_SIZE + 1]);
            connection.end();
        })) {
            CallTemplate template = template(server.url("/f"), Map.of("chunk_size", BIG_CHUNK));

            assertThatThrownBy(() -> call(template, Map.of())).isInstanceOf(UtcpException.class).hasMessageContaining(
                    "longer than 16777216 bytes in total");
        }
    }

    @Test
    void streamedBinaryMayExceedSixteenMebibytesInTotal() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
            connection.chunk(new byte[HttpResponses.MAX_BODY_SIZE + 1]);
            connection.end();
        });
                ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(), template(
                        server.url("/f"), Map.of("chunk_size", BIG_CHUNK)))) {
            List<Object> chunks = new ArrayList<>();
            stream.forEachRemaining(chunks::add);

            assertThat(chunks.stream().mapToInt(chunk -> ((byte[]) chunk).length).sum()).isEqualTo(
                    HttpResponses.MAX_BODY_SIZE + 1);
        }
    }

    @Test
    void binaryIsDeliveredInChunksOfAtMostTheChunkSize() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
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
        }
    }

    @Test
    void otherContentTypeIsBinaryAndCallToolJoinsTheChunks() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "text/csv");
            connection.chunk("abcdefghij");
            connection.end();
        })) {
            Object result = call(template(server.url("/f"), Map.of("chunk_size", 4)), Map.of());

            assertThat((byte[]) result).asString(StandardCharsets.UTF_8).isEqualTo("abcdefghij");
        }
    }

    @Test
    void toolCallWaitsForTheResponseHeadersAsLongAsTheTemplateTimeout() {
        FakeHttpClient fake = new FakeHttpClient(request -> FakeHttpClient.Reply.of(200, "application/json", "{}"));
        UtcpRegistry fakeRegistry = TestSupport.registry(fake.factory());
        CallTemplate template = TestSupport.template(fakeRegistry, Map.of("name", "data", "call_template_type",
                "streamable_http", "url", "https://api.example.com/x", "timeout", 1234));

        new StreamableHttpCommunicationProtocol(fakeRegistry).callTool(TestSupport.client(), "data.tool", Map.of(),
                template);

        assertThat(fake.requests()).singleElement().extracting(request -> request.timeout().orElseThrow())
                .isEqualTo(Duration.ofMillis(1234));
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
    void droppedNdjsonConnectionFailsWhileIterating() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunk("1\n");
        })) {
            assertThatThrownBy(() -> call(template(server.url("/f"), Map.of()), Map.of())).isInstanceOf(
                    UtcpException.class).hasMessageContaining("NDJSON");
        }
    }

    @Test
    void droppedBinaryConnectionFailsWhileIterating() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/octet-stream");
            connection.chunk("1\n");
        })) {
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
    void closingEarlyClosesTheConnection() throws Exception {
        try (RawServer server = new RawServer((index, headers, connection) -> {
            connection.head(200, "application/x-ndjson");
            connection.chunkUntilClientCloses("1\n");
        })) {
            ToolStream stream = protocol.callToolStreaming(TestSupport.client(), "data.tool", Map.of(), template(server
                    .url("/f"), Map.of()));
            stream.next();

            stream.close();

            assertThat(server.clientClosedWithin(Duration.ofSeconds(5))).isTrue();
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
