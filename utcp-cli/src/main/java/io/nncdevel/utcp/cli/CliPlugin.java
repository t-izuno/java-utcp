package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code cli} call template and a shared {@link CliCommunicationProtocol} with the default limits.
 */
public final class CliPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public CliPlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(CliCallTemplate.TYPE, CliCallTemplate.class, new CliCallTemplateSerializer(),
                false);
        registry.registerCommunicationProtocol(CliCallTemplate.TYPE, new CliCommunicationProtocol(registry), false);
    }
}
