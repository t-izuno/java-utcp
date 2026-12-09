package io.nncdevel.utcp.socket;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SocketMessagesTest {

    @ParameterizedTest
    @CsvSource({"127.0.0.1, tcp://127.0.0.1:9", "::1, tcp://[::1]:9", "[::1], tcp://[::1]:9"})
    void origin_bracketsAnIpv6LiteralOnce(String host, String expected) {
        assertThat(SocketMessages.origin("tcp", host, 9)).isEqualTo(URI.create(expected));
    }
}
