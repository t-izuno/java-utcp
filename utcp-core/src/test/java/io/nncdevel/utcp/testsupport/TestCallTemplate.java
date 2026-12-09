package io.nncdevel.utcp.testsupport;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * A call template used only by tests. It carries one protocol-specific field, {@code url}, so that variable
 * substitution and round trips can be observed.
 */
public record TestCallTemplate(String name, String callTemplateType, @Nullable Auth auth,
        @Nullable List<String> allowedCommunicationProtocols, @Nullable String url) implements CallTemplate {

    /** Serializer that converts the template through the shared call template fields plus {@code url}. */
    public static final Serializer<TestCallTemplate> SERIALIZER = new Serializer<>() {
        @Override
        public TestCallTemplate fromMap(MapReader map) {
            return new TestCallTemplate(map.callTemplateName(), map.requireString("call_template_type"),
                    map.callTemplateAuth(), map.allowedCommunicationProtocols(), map.optString("url"));
        }

        @Override
        public Map<String, Object> toMap(TestCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("url", value.url());
            return map;
        }
    };

    /**
     * Creates a template of the given type without auth or allowed protocols.
     *
     * @param name the name
     * @param type the call template type
     * @param url the url field
     * @return the template
     */
    public static TestCallTemplate of(String name, String type, @Nullable String url) {
        return new TestCallTemplate(name, type, null, null, url);
    }

    /**
     * Returns a registry with the core plugin and this template registered under each type.
     *
     * @param types the call template types to register
     * @return the registry
     */
    public static UtcpRegistry registry(String... types) {
        UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());
        for (String type : types) {
            registry.registerCallTemplate(type, TestCallTemplate.class, SERIALIZER, false);
        }
        return registry;
    }
}
