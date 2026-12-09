package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.security.CredentialLocations;
import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HandshakeRequestTest {

    @Test
    void toString_withCredentials_showsOnlyTheOriginAndTheHeaderNames() {
        HandshakeRequest request = new HandshakeRequest(URI.create("wss://api.example.com/ws?key=secret-query"),
                Map.of("Authorization", "Bearer secret-header"), "utcp-v1", CredentialLocations.NONE);

        assertThat(request).hasToString("HandshakeRequest[uri=wss://api.example.com, headers=[Authorization],"
                + " subprotocol=utcp-v1]");
    }
}
