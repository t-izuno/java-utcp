package io.nncdevel.utcp.file;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpPlugin;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Stand-in for the {@code http} call template of utcp-http, which protocol modules must not depend on. It keeps the
 * fields the OpenAPI converter writes that the tests inspect.
 */
record TestHttpCallTemplate(String name, @Nullable Auth auth, @Nullable List<String> allowedCommunicationProtocols,
        String httpMethod, String url) implements CallTemplate {

    static final UtcpPlugin PLUGIN = registry -> registry.registerCallTemplate("http", TestHttpCallTemplate.class,
            new Serializer<>() {
                @Override
                public TestHttpCallTemplate fromMap(MapReader map) {
                    return new TestHttpCallTemplate(map.callTemplateName(), map.callTemplateAuth(), map
                            .allowedCommunicationProtocols(), map.requireString("http_method"),
                            map.requireString(
                                    "url"));
                }

                @Override
                public Map<String, Object> toMap(TestHttpCallTemplate value, UtcpRegistry registry) {
                    Map<String, Object> map = registry.callTemplateBaseMap(value);
                    map.put("http_method", value.httpMethod());
                    map.put("url", value.url());
                    return map;
                }
            }, false);

    @Override
    public String callTemplateType() {
        return "http";
    }

    /** Returns a registry with the core types, the file protocol, and this stand-in. */
    static UtcpRegistry registry() {
        return UtcpRegistry.of(new CorePlugin(), new FilePlugin(), PLUGIN);
    }
}
