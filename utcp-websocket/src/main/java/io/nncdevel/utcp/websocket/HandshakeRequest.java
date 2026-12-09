package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.security.CredentialLocations;
import io.nncdevel.utcp.security.TrustBoundary;
import java.net.URI;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Everything that identifies an opening handshake. Equal requests may share one kept-alive connection.
 *
 * @param uri the WebSocket URL, including an API key query parameter when the authentication puts one there
 * @param headers the handshake headers in sending order, including authentication headers
 * @param subprotocol the requested subprotocol, or {@code null}
 * @param credentials the header and query parameter names that carry credentials not recognizable by name
 */
record HandshakeRequest(URI uri, Map<String, String> headers, @Nullable String subprotocol,
        CredentialLocations credentials) {

    /** Copies the headers into an unmodifiable map that keeps their order. */
    HandshakeRequest {
        Objects.requireNonNull(uri, "uri");
        Objects.requireNonNull(credentials, "credentials");
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }

    @Override
    public String toString() {
        return "HandshakeRequest[uri=" + TrustBoundary.redact(uri) + ", headers="
                + headers.keySet() + ", subprotocol=" + subprotocol + "]";
    }
}
