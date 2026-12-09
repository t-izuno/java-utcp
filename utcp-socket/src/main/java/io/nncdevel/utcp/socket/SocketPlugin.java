package io.nncdevel.utcp.socket;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code tcp} and {@code udp} call templates and communication protocols.
 *
 * <p>
 * Both protocols open a socket per call and keep nothing between calls, so they are registered as shared instances.
 */
public final class SocketPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public SocketPlugin() {
        // Stateless.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(TcpCallTemplate.TYPE, TcpCallTemplate.class, new TcpCallTemplateSerializer(),
                false);
        registry.registerCallTemplate(UdpCallTemplate.TYPE, UdpCallTemplate.class, new UdpCallTemplateSerializer(),
                false);
        registry.registerCommunicationProtocol(TcpCallTemplate.TYPE, new TcpCommunicationProtocol(registry), false);
        registry.registerCommunicationProtocol(UdpCallTemplate.TYPE, new UdpCommunicationProtocol(registry), false);
    }
}
