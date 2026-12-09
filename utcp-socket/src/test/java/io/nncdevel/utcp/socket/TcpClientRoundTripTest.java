package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Calls a tcp tool through a client, which converts the tool's call template to a map and back on every call. */
class TcpClientRoundTripTest {

    private static final byte[] RAW_RESPONSE = {(byte) 0xFF, 0, 1};

    @TempDir
    Path rootDir;

    @Test
    void rawBytesResponseIsReturnedAsBase64ThroughTheClient() throws Exception {
        AtomicInteger serverPort = new AtomicInteger();
        try (TcpServer server = new TcpServer((in, out) -> {
            DataInputStream input = new DataInputStream(in);
            String request = new String(input.readNBytes(input.readInt()), StandardCharsets.UTF_8);
            byte[] response = request.contains("\"utcp\"")
                    ? manual(serverPort.get()).getBytes(
                            StandardCharsets.UTF_8)
                    : RAW_RESPONSE;
            DataOutputStream output = new DataOutputStream(out);
            output.writeInt(response.length);
            output.write(response);
            output.flush();
        })) {
            serverPort.set(server.port());
            UtcpRegistry registry = UtcpRegistry.defaultRegistry();
            try (UtcpClient client = Utcp.createClient(rootDir, registry.configFromMap(Map.of()), registry)) {
                RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                        "sock", "call_template_type", "tcp", "host", "127.0.0.1", "port", server.port(),
                        "framing_strategy", "length_prefix")));
                assertThat(result.errors()).isEmpty();

                assertThat(client.callTool("sock.raw", Map.of()))
                        .isEqualTo(Base64.getEncoder().encodeToString(RAW_RESPONSE));
            }
        }
    }

    @Test
    void loopbackDiscoveredManualToolWhoseHostVariableExpandsToLoopbackIsCalled() throws Exception {
        AtomicInteger serverPort = new AtomicInteger();
        try (TcpServer server = new TcpServer((in, out) -> {
            DataInputStream input = new DataInputStream(in);
            String request = new String(input.readNBytes(input.readInt()), StandardCharsets.UTF_8);
            byte[] response = request.contains("\"utcp\"")
                    ? manualWithHostVariable(serverPort.get()).getBytes(StandardCharsets.UTF_8)
                    : "pong".getBytes(StandardCharsets.UTF_8);
            DataOutputStream output = new DataOutputStream(out);
            output.writeInt(response.length);
            output.write(response);
            output.flush();
        })) {
            serverPort.set(server.port());
            UtcpRegistry registry = UtcpRegistry.defaultRegistry();
            UtcpClientConfig config = UtcpClientConfig.builder().variable("sock_HOST", "127.0.0.1").build();
            try (UtcpClient client = Utcp.createClient(rootDir, config, registry)) {
                RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                        "sock", "call_template_type", "tcp", "host", "127.0.0.1", "port", server.port(),
                        "framing_strategy", "length_prefix")));
                assertThat(result.errors()).isEmpty();

                assertThat(client.callTool("sock.ping", Map.of())).isEqualTo("pong");
            }
        }
    }

    private static String manualWithHostVariable(int toolPort) {
        return """
                {"tools": [{"name": "ping", "description": "Pings", "tool_call_template":
                  {"name": "sock", "call_template_type": "tcp", "host": "${HOST}", "port": %d,
                   "framing_strategy": "length_prefix", "response_byte_format": "UTF-8"}}]}
                """.formatted(toolPort);
    }

    private static String manual(int toolPort) {
        return """
                {"tools": [{"name": "raw", "description": "Returns raw bytes", "tool_call_template":
                  {"name": "sock", "call_template_type": "tcp", "host": "127.0.0.1", "port": %d,
                   "framing_strategy": "length_prefix", "response_byte_format": null}}]}
                """.formatted(toolPort);
    }
}
