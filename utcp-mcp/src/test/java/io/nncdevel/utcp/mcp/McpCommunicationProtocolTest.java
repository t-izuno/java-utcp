package io.nncdevel.utcp.mcp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.registry.UtcpRegistry;
import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class McpCommunicationProtocolTest {

    private static final UtcpRegistry REGISTRY = UtcpRegistry.fromServiceLoader(
            McpCommunicationProtocolTest.class.getClassLoader());

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "PT-1S"})
    void constructor_requestTimeoutNotPositive_isRejected(String timeout) {
        assertThatThrownBy(() -> new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY.jsonCodec(),
                Duration.parse(timeout)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("requestTimeout must be positive");
    }
}
