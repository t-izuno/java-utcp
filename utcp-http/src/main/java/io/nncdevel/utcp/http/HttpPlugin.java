package io.nncdevel.utcp.http;

import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;

/**
 * Registers the {@code http}, {@code sse}, and {@code streamable_http} call template types and their protocols.
 *
 * <p>
 * The protocols are registered as shared instances: they hold no state per client apart from the OAuth2 token cache,
 * which is keyed by the full credential configuration. They are built from the registry's HTTP client factory and JSON
 * codec, so install this plugin after any custom factory or codec is set on the registry builder.
 */
public final class HttpPlugin implements UtcpPlugin {

    /** Creates the plugin; {@link java.util.ServiceLoader} calls this constructor. */
    public HttpPlugin() {
        // The plugin is stateless; everything happens in register.
    }

    @Override
    public void register(UtcpRegistry registry) {
        registry.registerCallTemplate(HttpCallTemplate.TYPE, HttpCallTemplate.class, CallTemplateSerializers.HTTP,
                false);
        registry.registerCallTemplate(SseCallTemplate.TYPE, SseCallTemplate.class, CallTemplateSerializers.SSE, false);
        registry.registerCallTemplate(StreamableHttpCallTemplate.TYPE, StreamableHttpCallTemplate.class,
                CallTemplateSerializers.STREAMABLE_HTTP, false);
        registry.registerCommunicationProtocol(HttpCallTemplate.TYPE, new HttpCommunicationProtocol(registry), false);
        registry.registerCommunicationProtocol(SseCallTemplate.TYPE, new SseCommunicationProtocol(registry), false);
        registry.registerCommunicationProtocol(StreamableHttpCallTemplate.TYPE,
                new StreamableHttpCommunicationProtocol(registry), false);
    }
}
