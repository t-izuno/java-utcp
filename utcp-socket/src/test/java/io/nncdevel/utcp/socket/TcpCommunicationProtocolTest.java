package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class TcpCommunicationProtocolTest {

    private final UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());

    private final TcpCommunicationProtocol protocol = new TcpCommunicationProtocol(registry);

    private final UtcpClient caller = new UnusedClient();

    private TcpCallTemplate template(int port, Map<String, ?> fields) {
        Map<String, @Nullable Object> map = new HashMap<>(fields);
        map.put("call_template_type", "tcp");
        map.putIfAbsent("name", "sock");
        map.put("host", "127.0.0.1");
        map.put("port", port);
        return (TcpCallTemplate) registry.callTemplateFromMap(map);
    }

    /** Reads one NUL-delimited request. */
    private static String readUntilNul(InputStream in) throws IOException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        for (int b = in.read(); b > 0; b = in.read()) {
            request.write(b);
        }
        return request.toString(StandardCharsets.UTF_8);
    }

    /** Reads the NUL-delimited request, then sends the answer and its NUL one byte at a time with a pause between. */
    private static TcpServer trickling(String answer, Duration pause) throws IOException {
        return new TcpServer((in, out) -> {
            readUntilNul(in);
            for (byte b : (answer + "\0").getBytes(StandardCharsets.UTF_8)) {
                Thread.sleep(pause);
                out.write(b);
                out.flush();
            }
        });
    }

    @Test
    void registerManual_sendsTheFramedDiscoveryMessageAndReadsTheManual() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TcpServer server = new TcpServer((in, out) -> {
            received.add(readUntilNul(in));
            out.write("{\"tools\": [{\"name\": \"get\", \"description\": \"Gets\"}]}\0".getBytes(
                    StandardCharsets.UTF_8));
        })) {
            TcpCallTemplate manualTemplate = template(server.port(), Map.of("framing_strategy", "delimiter"));

            RegisterManualResult result = protocol.registerManual(caller, manualTemplate);

            assertThat(result.success()).as("errors: %s", result.errors()).isTrue();
            assertThat(registry.jsonCodec().parseJson(received.get(0))).isEqualTo(Map.of("type", "utcp"));
            assertThat(result.manual().tools()).singleElement()
                    .satisfies(tool -> assertThat(tool.toolCallTemplate()).isEqualTo(manualTemplate));
        }
    }

    @Test
    void registerManual_withInvalidManual_fails() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            readUntilNul(in);
            out.write("not a manual\0".getBytes(StandardCharsets.UTF_8));
        })) {
            RegisterManualResult result = protocol.registerManual(caller, template(server.port(),
                    Map.of("framing_strategy", "delimiter")));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).isNotEmpty();
        }
    }

    @Test
    void registerManual_withUnreachableServer_fails() throws IOException {
        RegisterManualResult result = protocol.registerManual(caller, template(TcpServer.closedPort(),
                Map.of()));

        assertThat(result.success()).isFalse();
    }

    @Test
    void manual_discoveredFromARemoteHost_mayNotDeclareLoopbackDestinations() {
        SocketMessages messages = new SocketMessages(registry);
        TcpCallTemplate manualTemplate = template(9000, Map.of());
        byte[] loopbackTool = """
                {"tools": [{"name": "t", "description": "", "tool_call_template":
                  {"call_template_type": "tcp", "host": "::1", "port": 22}}]}""".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> messages.manual(manualTemplate, loopbackTool, null, SocketMessages.origin("tcp",
                "tools.example.com", 9000))).isInstanceOf(UtcpSecurityException.class).hasMessageContaining("loopback");
        assertThat(messages.manual(manualTemplate, loopbackTool, null, SocketMessages.origin("tcp", "127.0.0.1", 9000))
                .success()).isTrue();
    }

    @Test
    void registerManual_recordsTheServerOriginAsTheDiscoveryUrl() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            readUntilNul(in);
            out.write("{\"tools\": []}\0".getBytes(StandardCharsets.UTF_8));
        })) {
            RegisterManualResult result = protocol.registerManual(caller, template(server.port(),
                    Map.of("framing_strategy", "delimiter")));

            assertThat(result.discoveryUrl()).isEqualTo(URI.create("tcp://127.0.0.1:" + server.port()));
        }
    }

    @Test
    void callTool_withLengthPrefixFraming_sendsJsonArgumentsAndDecodesTheAnswer() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TcpServer server = new TcpServer((in, out) -> {
            int length = in.read() << 8 | in.read();
            received.add(new String(in.readNBytes(length), StandardCharsets.UTF_8));
            byte[] answer = "price €5".getBytes(StandardCharsets.UTF_8);
            out.write(new byte[]{0, (byte) answer.length});
            out.write(answer);
        })) {
            Object result = protocol.callTool(caller, "sock.t", Map.of("q", "x", "n", 2), template(server.port(),
                    Map.of("framing_strategy", "length_prefix", "length_prefix_bytes", 2)));

            assertThat(result).isEqualTo("price €5");
            assertThat(registry.jsonCodec().parseJson(received.get(0))).isEqualTo(Map.of("q", "x", "n", 2));
        }
    }

    @Test
    void callTool_withTextTemplate_substitutesTheArguments() throws IOException {
        List<String> received = new CopyOnWriteArrayList<>();
        try (TcpServer server = new TcpServer((in, out) -> {
            received.add(readUntilNul(in));
            out.write("ok\0".getBytes(StandardCharsets.UTF_8));
        })) {
            protocol.callTool(caller, "sock.t", Map.of("cmd", "SET", "value", 25, "who", "a\"b"),
                    template(server.port(), Map.of("framing_strategy", "delimiter", "request_data_format", "text",
                            "request_data_template", "CMD:UTCP_ARG_cmd_UTCP_ARG VAL:UTCP_ARG_value_UTCP_ARG")));
            protocol.callTool(caller, "sock.t", Map.of("who", "a\",\"admin\":\"1"), template(server.port(),
                    Map.of("framing_strategy", "delimiter", "request_data_format", "text",
                            "request_data_template",
                            "{\"who\": \"UTCP_ARG_who_UTCP_ARG\", \"x\": UTCP_ARG_x_UTCP_ARG}")));

            assertThat(received.get(0)).isEqualTo("CMD:SET VAL:25");
            assertThat(received.get(1))
                    .isEqualTo("{\"who\": \"a\\\",\\\"admin\\\":\\\"1\", \"x\": UTCP_ARG_x_UTCP_ARG}");
        }
    }

    @Test
    void callTool_withStreamFraming_readsUntilTheServerCloses() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            in.readNBytes("{}".length());
            out.write("part1,".getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.write("part2".getBytes(StandardCharsets.UTF_8));
        })) {
            assertThat(protocol.callTool(caller, "sock.t", Map.of(), template(server.port(), Map.of())))
                    .isEqualTo("part1,part2");
        }
    }

    @Test
    void callTool_withoutResponseCharset_returnsBase64() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            in.readNBytes("{}".length());
            out.write(new byte[]{(byte) 0xFF, 0, 1});
        })) {
            Map<String, @Nullable Object> fields = new HashMap<>();
            fields.put("response_byte_format", null);
            fields.put("framing_strategy", "fixed_length");
            fields.put("fixed_message_length", 3);

            assertThat(protocol.callTool(caller, "sock.t", Map.of(), template(server.port(), fields)))
                    .isEqualTo(Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, 0, 1}));
        }
    }

    @Test
    void callTool_withBytesInvalidForTheCharset_fails() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            in.readNBytes("{}".length());
            out.write(new byte[]{(byte) 0xC3, 0x28});
        })) {
            TcpCallTemplate template = template(server.port(), Map.of());

            assertThatThrownBy(() -> protocol.callTool(caller, "sock.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("not valid utf-8");
        }
    }

    @Test
    void callTool_whenTheServerDoesNotAnswer_timesOut() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> in.readAllBytes())) {
            TcpCallTemplate template = template(server.port(), Map.of("framing_strategy", "delimiter",
                    "timeout", 300));

            assertThatThrownBy(() -> protocol.callTool(caller, "sock.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("timed out after 300 ms");
        }
    }

    @Test
    void callTool_whenTheServerTricklesTheAnswerPastTheTimeout_timesOut() throws IOException {
        try (TcpServer server = trickling("slow answer", Duration.ofMillis(100))) {
            TcpCallTemplate template = template(server.port(), Map.of("framing_strategy", "delimiter",
                    "timeout", 300));

            assertThatThrownBy(() -> protocol.callTool(caller, "sock.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("timed out after 300 ms");
        }
    }

    @Test
    void callTool_whenTheServerNeverReadsALargeRequest_timesOut() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> Thread.sleep(Duration.ofSeconds(10)))) {
            TcpCallTemplate template = template(server.port(), Map.of("timeout", 300));
            Map<String, Object> largeRequest = Map.of("q", "x".repeat(32 * 1024 * 1024));

            assertThatThrownBy(() -> protocol.callTool(caller, "sock.t", largeRequest, template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("timed out after 300 ms");
        }
    }

    @Test
    void callTool_withUnreachableServer_fails() throws IOException {
        TcpCallTemplate template = template(TcpServer.closedPort(), Map.of());

        assertThatThrownBy(() -> protocol.callTool(caller, "sock.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessageContaining("TCP tool call 'sock.t' failed");
    }

    @Test
    void callToolStreaming_yieldsTheWholeResultOnce() throws IOException {
        try (TcpServer server = new TcpServer((in, out) -> {
            in.readNBytes("{}".length());
            out.write("all".getBytes(StandardCharsets.UTF_8));
        })) {
            try (ToolStream stream = protocol.callToolStreaming(caller, "sock.t", Map.of(), template(server.port(),
                    Map.of()))) {
                assertThat(stream.next()).isEqualTo("all");
                assertThat(stream.hasNext()).isFalse();
            }
        }
    }

    @Test
    void methods_withAnotherTemplateType_areRejected() {
        CallTemplate other = new OtherTemplate();

        assertThatThrownBy(() -> protocol.callTool(caller, "x.t", Map.of(), other))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> protocol.registerManual(caller, other)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> protocol.deregisterManual(caller, other))
                .isInstanceOf(IllegalArgumentException.class);
        protocol.deregisterManual(caller, template(1, Map.of()));
    }
}
