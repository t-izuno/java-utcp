package io.nncdevel.utcp.text;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code text} call template type and a shared {@link TextCommunicationProtocol}.
 *
 * <p>
 * Listed in {@code META-INF/services/io.nncdevel.utcp.registry.UtcpPlugin}, so {@link UtcpRegistry#defaultRegistry()}
 * installs it when this module is on the class path. Converting OpenAPI content also needs the {@code http} call
 * template type, which utcp-http registers.
 *
 * @since 0.1.0
 */
public final class TextPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public TextPlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(TextCallTemplate.TYPE, TextCallTemplate.class,
                new TextCallTemplate.TextCallTemplateSerializer(), false);
        registry.registerCommunicationProtocol(TextCallTemplate.TYPE, new TextCommunicationProtocol(registry), false);
    }
}
