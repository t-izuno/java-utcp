package io.nncdevel.utcp.mcp;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code mcp} call template type and a factory of {@link McpCommunicationProtocol}.
 *
 * <p>
 * Listed in {@code META-INF/services/io.nncdevel.utcp.registry.UtcpPlugin}, so {@link UtcpRegistry#defaultRegistry()}
 * installs it when this module is on the class path. The protocol holds sessions and child processes, so each client
 * creates its own instance from the factory and closes it with the client.
 *
 * @since 0.1.0
 */
public final class McpPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public McpPlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(McpCallTemplate.TYPE, McpCallTemplate.class,
                new McpCallTemplate.McpCallTemplateSerializer(), false);
        registry.registerCommunicationProtocolFactory(McpCallTemplate.TYPE,
                () -> new McpCommunicationProtocol(registry.httpClientFactory(), registry.jsonCodec()), false);
    }
}
