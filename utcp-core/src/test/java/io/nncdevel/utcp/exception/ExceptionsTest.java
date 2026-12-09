package io.nncdevel.utcp.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExceptionsTest {

    @Test
    void variableNotFoundNamesTheVariableInMessageAndAccessor() {
        UtcpVariableNotFoundException e = new UtcpVariableNotFoundException("weather__api_API_KEY");

        assertThat(e.variableName()).isEqualTo("weather__api_API_KEY");
        assertThat(e).hasMessageContaining("'weather__api_API_KEY'").isInstanceOf(UtcpException.class);
    }

    @Test
    void protocolCloseCountsFailuresAndKeepsThemAsSuppressed() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalStateException second = new IllegalStateException("second");

        UtcpProtocolCloseException e = new UtcpProtocolCloseException(List.of(first, second), 3);

        assertThat(e).hasMessage("2 of 3 communication protocols failed to close").isInstanceOf(UtcpException.class);
        assertThat(e.getSuppressed()).containsExactly(first, second);
    }

    @Test
    void serializerValidationKeepsMessageAndCause() {
        IOException cause = new IOException("broken");

        UtcpSerializerValidationException e = new UtcpSerializerValidationException("tools[0].name is required",
                cause);

        assertThat(e).hasMessage("tools[0].name is required").hasCause(cause).isInstanceOf(UtcpException.class);
        assertThat(new UtcpSerializerValidationException("x")).hasNoCause();
    }

    @Test
    void baseExceptionIsUnchecked() {
        IOException cause = new IOException("io");

        assertThat(new UtcpException("m", cause)).isInstanceOf(RuntimeException.class).hasMessage("m").hasCause(
                cause);
        assertThat(new UtcpException("m")).hasNoCause();
    }
}
