package io.nncdevel.utcp.file;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code file} call template type and a shared {@link FileCommunicationProtocol} with the default size
 * limit.
 *
 * <p>
 * Listed in {@code META-INF/services/io.nncdevel.utcp.registry.UtcpPlugin}, so {@link UtcpRegistry#defaultRegistry()}
 * installs it when this module is on the class path. Converting OpenAPI files also needs the {@code http} call template
 * type, which utcp-http registers. To use another size limit, register a {@link FileCommunicationProtocol} for
 * {@code file} with replacement.
 *
 * @since 0.1.0
 */
public final class FilePlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public FilePlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(FileCallTemplate.TYPE, FileCallTemplate.class,
                new FileCallTemplate.FileCallTemplateSerializer(), false);
        registry.registerCommunicationProtocol(FileCallTemplate.TYPE, new FileCommunicationProtocol(registry), false);
    }
}
