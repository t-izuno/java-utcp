package io.nncdevel.utcp.openapi;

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
 * Stand-in for the {@code http} call template of utcp-http, which this module must not depend on. It keeps the fields
 * of the UTCP API reference that the converter writes, so tests can inspect them through the registry.
 */
record TestHttpCallTemplate(String name, @Nullable Auth auth, @Nullable List<String> allowedCommunicationProtocols,
        String httpMethod, String url, @Nullable String contentType, @Nullable String bodyField,
        @Nullable List<String> headerFields) implements CallTemplate {

    static final Serializer<TestHttpCallTemplate> SERIALIZER = new Serializer<>() {
        @Override
        public TestHttpCallTemplate fromMap(MapReader map) {
            return new TestHttpCallTemplate(map.callTemplateName(), map.callTemplateAuth(),
                    map.allowedCommunicationProtocols(), map.requireString("http_method"), map.requireString("url"),
                    map.optString("content_type"), map.optString("body_field"), map.optStringList("header_fields"));
        }

        @Override
        public Map<String, Object> toMap(TestHttpCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("http_method", value.httpMethod());
            map.put("url", value.url());
            map.put("content_type", value.contentType());
            map.put("body_field", value.bodyField());
            map.put("header_fields", value.headerFields());
            return map;
        }
    };

    static final UtcpPlugin PLUGIN = registry -> registry.registerCallTemplate("http", TestHttpCallTemplate.class,
            SERIALIZER, false);

    @Override
    public String callTemplateType() {
        return "http";
    }

    static UtcpRegistry registry() {
        return UtcpRegistry.of(new CorePlugin(), PLUGIN);
    }
}
