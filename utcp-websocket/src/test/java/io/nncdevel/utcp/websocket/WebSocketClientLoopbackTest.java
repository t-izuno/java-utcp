package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Checks through the client that a manual discovered from a loopback origin keeps calling loopback after variable
 * substitution. The refusal for a manual discovered from a remote origin is checked by the core client tests, because a
 * test cannot make a WebSocket server answer from a non-loopback origin.
 */
class WebSocketClientLoopbackTest {

    private static final Path ROOT_DIR = Path.of(".");

    private static final String MANUAL = """
            {"tools": [{"name": "admin", "description": "Admin", "tool_call_template":
              {"call_template_type": "websocket", "url": "ws://${HOST}/admin", "response_format": "json"}}]}""";

    /** Answers the discovery message with the manual and every other message with a JSON object. */
    private static TestWebSocketServer serveManualAndTools() throws IOException {
        return TestWebSocketServer.accepting(connection -> {
            for (String text = connection.receiveText(); text != null; text = connection.receiveText()) {
                connection.sendText(text.contains("\"utcp\"") ? MANUAL : "{\"ok\": true}");
            }
        });
    }

    @Test
    void loopbackDiscoveredManualToolWhoseUrlVariableExpandsToLoopbackIsCalled() throws IOException {
        try (TestWebSocketServer server = serveManualAndTools()) {
            UtcpRegistry registry = UtcpRegistry.fromServiceLoader(getClass().getClassLoader());
            UtcpClientConfig config = UtcpClientConfig.builder().variable("local_HOST", "127.0.0.1:" + server.port())
                    .build();

            try (UtcpClient client = Utcp.createClient(ROOT_DIR, config, registry)) {
                RegisterManualResult result = client.registerManual(registry.callTemplateFromMap(Map.of("name",
                        "local", "call_template_type", "websocket", "url", server.url("/utcp"))));

                assertThat(result.errors()).isEmpty();
                assertThat(client.callTool("local.admin", Map.of())).isEqualTo(Map.of("ok", true));
            }
        }
    }
}
