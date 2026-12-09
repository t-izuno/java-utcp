package io.nncdevel.utcp.websocket;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code websocket} call template and communication protocol.
 *
 * <p>
 * The protocol holds connections, so it is registered as a factory: every client creates its own instance and closes it
 * when the client is closed.
 */
public final class WebSocketPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public WebSocketPlugin() {
        // Stateless.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(WebSocketCallTemplate.TYPE, WebSocketCallTemplate.class,
                new WebSocketCallTemplateSerializer(), false);
        registry.registerCommunicationProtocolFactory(WebSocketCallTemplate.TYPE,
                () -> new WebSocketCommunicationProtocol(registry), false);
    }
}
