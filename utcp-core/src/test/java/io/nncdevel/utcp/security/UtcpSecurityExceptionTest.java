package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import org.junit.jupiter.api.Test;

class UtcpSecurityExceptionTest {

    @Test
    void constructorKeepsTheMessageAndTheExceptionIsAUtcpException() {
        assertThat(new UtcpSecurityException("refused")).hasMessage("refused").isInstanceOf(UtcpException.class);
    }
}
