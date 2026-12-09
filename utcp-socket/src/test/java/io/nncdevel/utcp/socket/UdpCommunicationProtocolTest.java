package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class UdpCommunicationProtocolTest {

    private final UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());

    private final UdpCommunicationProtocol protocol = new UdpCommunicationProtocol(registry);

    private final UtcpClient caller = new UnusedClient();

    /**
     * Answers every request datagram with a fixed list of datagrams, pausing a millisecond between them so that the
     * receive buffer of the client does not overflow and drop datagrams.
     */
    private static final class UdpServer implements AutoCloseable {

        private final DatagramSocket socket;

        private final List<String> received = new CopyOnWriteArrayList<>();

        UdpServer(List<String> answers, boolean spoofFirst) throws IOException {
            this(spoofFirst, answers.stream().map(answer -> answer.getBytes(StandardCharsets.UTF_8)).toList());
        }

        private UdpServer(boolean spoofFirst, List<byte[]> answers) throws IOException {
            socket = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            Thread.ofVirtual().start(() -> serve(answers, spoofFirst));
        }

        /** Answers with {@code count} datagrams of {@code size} zero bytes, then with the extra datagrams. */
        static UdpServer answeringWithZeros(int count, int size, List<byte[]> extra) throws IOException {
            List<byte[]> answers = new ArrayList<>(Collections.nCopies(count, new byte[size]));
            answers.addAll(extra);
            return new UdpServer(false, answers);
        }

        int port() {
            return socket.getLocalPort();
        }

        List<String> received() {
            return received;
        }

        private void serve(List<byte[]> answers, boolean spoofFirst) {
            byte[] buffer = new byte[65_535];
            while (!socket.isClosed()) {
                try {
                    answer(buffer, answers, spoofFirst);
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void answer(byte[] buffer, List<byte[]> answers, boolean spoofFirst) throws IOException {
            DatagramPacket request = new DatagramPacket(buffer, buffer.length);
            socket.receive(request);
            received.add(new String(request.getData(), 0, request.getLength(), StandardCharsets.UTF_8));
            SocketAddress client = request.getSocketAddress();
            if (spoofFirst) {
                sendSpoofed(client);
            }
            for (byte[] answer : answers) {
                socket.send(new DatagramPacket(answer, answer.length, client));
                pause();
            }
        }

        private static void pause() throws IOException {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }

        private static void sendSpoofed(SocketAddress client) throws IOException {
            try (DatagramSocket other = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(),
                    0))) {
                byte[] spoofed = "spoofed".getBytes(StandardCharsets.UTF_8);
                other.send(new DatagramPacket(spoofed, spoofed.length, client));
            }
        }

        @Override
        public void close() {
            socket.close();
        }
    }

    private UdpCallTemplate template(int port, Map<String, ?> fields) {
        Map<String, @Nullable Object> map = new HashMap<>(fields);
        map.put("call_template_type", "udp");
        map.putIfAbsent("name", "udp_tools");
        map.put("host", "127.0.0.1");
        map.put("port", port);
        return (UdpCallTemplate) registry.callTemplateFromMap(map);
    }

    @Test
    void callTool_withSeveralResponseDatagrams_concatenatesThemInOrder() throws IOException {
        try (UdpServer server = new UdpServer(List.of("one,", "two,", "three"), false)) {
            Object result = protocol.callTool(caller, "udp_tools.t", Map.of("q", "x"), template(server.port(),
                    Map.of("number_of_response_datagrams", 3)));

            assertThat(result).isEqualTo("one,two,three");
            assertThat(registry.jsonCodec().parseJson(server.received().get(0))).isEqualTo(Map.of("q", "x"));
        }
    }

    @Test
    void callTool_withTextTemplate_sendsTheSubstitutedText() throws IOException {
        try (UdpServer server = new UdpServer(List.of("pong"), false)) {
            Object result = protocol.callTool(caller, "udp_tools.t", Map.of("host", "a"), template(server.port(),
                    Map.of("request_data_format", "text", "request_data_template", "PING UTCP_ARG_host_UTCP_ARG")));

            assertThat(result).isEqualTo("pong");
            assertThat(server.received()).containsExactly("PING a");
        }
    }

    @Test
    void callTool_ignoresDatagramsFromOtherAddresses() throws IOException {
        try (UdpServer server = new UdpServer(List.of("genuine"), true)) {
            assertThat(protocol.callTool(caller, "udp_tools.t", Map.of(), template(server.port(), Map.of())))
                    .isEqualTo("genuine");
        }
    }

    @Test
    void callTool_withFewerDatagramsThanExpected_timesOutInsteadOfReturningAPart() throws IOException {
        try (UdpServer server = new UdpServer(List.of("only one"), false)) {
            UdpCallTemplate template = template(server.port(), Map.of("number_of_response_datagrams", 2,
                    "timeout", 300));

            assertThatThrownBy(() -> protocol.callTool(caller, "udp_tools.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("Received 1 of 2");
        }
    }

    @Test
    void callTool_withUnresolvableHost_failsNamingTheHost() {
        UdpCallTemplate template = new UdpCallTemplate("udp_tools", "unknown.invalid", 9, 1, RequestDataFormat.JSON,
                null, "utf-8", 1_000, null);

        assertThatThrownBy(() -> protocol.callTool(caller, "udp_tools.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessage("Unknown UDP host: unknown.invalid");
    }

    @Test
    void callTool_toAPortNothingListensOn_failsNamingTheTool() throws IOException {
        int closedPort;
        try (DatagramSocket unused = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            closedPort = unused.getLocalPort();
        }
        UdpCallTemplate template = template(closedPort, Map.of("timeout", 5_000));

        assertThatThrownBy(() -> protocol.callTool(caller, "udp_tools.t", Map.of(), template))
                .isInstanceOf(UtcpException.class).hasMessageStartingWith("UDP tool call 'udp_tools.t' failed: ")
                .hasCauseInstanceOf(PortUnreachableException.class);
    }

    @Test
    void callTool_withoutExpectedResponse_returnsAnEmptyStringAfterSending() throws IOException {
        try (UdpServer server = new UdpServer(List.of(), false)) {
            Object result = protocol.callTool(caller, "udp_tools.t", Map.of("fire", true), template(server.port(),
                    Map.of("number_of_response_datagrams", 0)));

            assertThat(result).isEqualTo("");
        }
    }

    @Test
    void callTool_withResponseOfExactly16MiB_returnsIt() throws IOException {
        try (UdpServer server = UdpServer.answeringWithZeros(512, 32 * 1024, List.of())) {
            Map<String, @Nullable Object> fields = new HashMap<>();
            fields.put("number_of_response_datagrams", 512);
            fields.put("timeout", 20_000);
            fields.put("response_byte_format", null);

            Object result = protocol.callTool(caller, "udp_tools.t", Map.of(), template(server.port(), fields));

            assertThat(Base64.getDecoder().decode((String) result)).hasSize(16 * 1024 * 1024);
        }
    }

    @Test
    void callTool_withResponseOneByteOver16MiB_fails() throws IOException {
        try (UdpServer server = UdpServer.answeringWithZeros(512, 32 * 1024, List.of(new byte[1]))) {
            UdpCallTemplate template = template(server.port(), Map.of("number_of_response_datagrams", 513,
                    "timeout", 20_000));

            assertThatThrownBy(() -> protocol.callTool(caller, "udp_tools.t", Map.of(), template))
                    .isInstanceOf(UtcpException.class).hasMessageContaining("exceeds 16777216 bytes");
        }
    }

    @Test
    void registerManual_readsTheManualFromTheResponseDatagrams() throws IOException {
        try (UdpServer server = new UdpServer(List.of("{\"tools\": [{\"name\": \"t\",", " \"description\": \"d\"}]}"),
                false)) {
            UdpCallTemplate manualTemplate = template(server.port(), Map.of("number_of_response_datagrams", 2));

            RegisterManualResult result = protocol.registerManual(caller, manualTemplate);

            assertThat(result.success()).as("errors: %s", result.errors()).isTrue();
            assertThat(registry.jsonCodec().parseJson(server.received().get(0))).isEqualTo(Map.of("type", "utcp"));
            assertThat(result.manual().tools().get(0).toolCallTemplate()).isEqualTo(manualTemplate);
        }
    }

    @Test
    void registerManual_recordsTheServerOriginAsTheDiscoveryUrl() throws IOException {
        try (UdpServer server = new UdpServer(List.of("{\"tools\": []}"), false)) {
            RegisterManualResult result = protocol.registerManual(caller, template(server.port(), Map.of()));

            assertThat(result.discoveryUrl()).isEqualTo(URI.create("udp://127.0.0.1:" + server.port()));
        }
    }

    @Test
    void registerManual_withoutResponseDatagrams_fails() {
        RegisterManualResult result = protocol.registerManual(caller, template(9, Map.of(
                "number_of_response_datagrams", 0)));

        assertThat(result.success()).isFalse();
        assertThat(result.errors().get(0)).contains("number_of_response_datagrams is 0");
    }

    @Test
    void registerManual_whenNothingArrives_fails() throws IOException {
        try (UdpServer server = new UdpServer(List.of(), false)) {
            RegisterManualResult result = protocol.registerManual(caller, template(server.port(),
                    Map.of("timeout", 200)));

            assertThat(result.success()).isFalse();
        }
    }

    @Test
    void callToolStreaming_yieldsTheWholeResultOnce() throws IOException {
        try (UdpServer server = new UdpServer(List.of("all"), false)) {
            try (ToolStream stream = protocol.callToolStreaming(caller, "udp_tools.t", Map.of(), template(server.port(),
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
