/**
 * The {@code websocket} communication protocol.
 *
 * <p>
 * The protocol is defined by the API reference of the UTCP specification
 * ({@code docs/api/plugins/communication_protocols/websocket}). Connections use {@link java.net.http.WebSocket}, built
 * from the {@link io.nncdevel.utcp.spi.HttpClientFactory} of the registry, and follow the client-enforced trust
 * boundary of {@code docs/security.md}: only {@code wss} URLs or {@code ws} URLs to a literal loopback address are
 * opened, redirects of the opening handshake are validated hop by hop, and credentials are not sent to another origin.
 */
@NullMarked
package io.nncdevel.utcp.websocket;

import org.jspecify.annotations.NullMarked;
