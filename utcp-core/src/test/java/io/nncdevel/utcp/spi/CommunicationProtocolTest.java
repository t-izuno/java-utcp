package io.nncdevel.utcp.spi;

import static org.assertj.core.api.Assertions.assertThatCode;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CommunicationProtocolTest {

    /** A protocol that holds no resources and so keeps the default {@code close}. */
    private static final class StatelessProtocol implements CommunicationProtocol {

        @Override
        public RegisterManualResult registerManual(UtcpClient caller, CallTemplate manualCallTemplate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void deregisterManual(UtcpClient caller, CallTemplate manualCallTemplate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Object callTool(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
                CallTemplate toolCallTemplate) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ToolStream callToolStreaming(UtcpClient caller, String toolName, Map<String, ?> toolArgs,
                CallTemplate toolCallTemplate) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void defaultCloseOfAProtocolWithoutResourcesSucceeds() {
        CommunicationProtocol protocol = new StatelessProtocol();

        assertThatCode(protocol::close).doesNotThrowAnyException();
        assertThatCode(protocol::close).as("closing again").doesNotThrowAnyException();
    }
}
