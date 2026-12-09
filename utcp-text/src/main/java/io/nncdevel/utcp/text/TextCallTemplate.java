package io.nncdevel.utcp.text;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code text} protocol: a UTCP manual or an OpenAPI document, in JSON or YAML, given as a string.
 *
 * <p>
 * Used as a manual call template, {@code content} is parsed into the manual. Used as a tool call template, calling the
 * tool returns {@code content} unchanged. The template never carries authentication of its own ({@link #auth()} is
 * always {@code null}); {@code auth_tools} is applied to the tools generated from an OpenAPI document.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param content the manual, OpenAPI document, or tool result text
 * @param baseUrl the base URL that replaces the server URLs of an OpenAPI document, or {@code null} to use the
 *     document's own servers
 * @param authTools the authentication applied to tools generated from an OpenAPI document, or {@code null}
 * @param allowedCommunicationProtocols the protocol types the manual's tools may use, or {@code null} for only
 *     {@code text}
 * @since 0.1.0
 */
public record TextCallTemplate(String name, String content, @Nullable String baseUrl, @Nullable Auth authTools,
        @Nullable List<String> allowedCommunicationProtocols) implements CallTemplate {

    /** The value of {@code call_template_type} for this template. */
    public static final String TYPE = "text";

    /**
     * Validates and copies the components.
     *
     * @throws NullPointerException if {@code name} or {@code content} is {@code null}
     */
    public TextCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(content, "content");
        allowedCommunicationProtocols = allowedCommunicationProtocols == null
                ? null
                : List.copyOf(allowedCommunicationProtocols);
    }

    /**
     * Creates a template with only a name and content.
     *
     * @param name the call template name; must not be {@code null}
     * @param content the manual, OpenAPI document, or tool result text; must not be {@code null}
     */
    public TextCallTemplate(String name, String content) {
        this(name, content, null, null, null);
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /**
     * Returns {@code null}: text call templates do not support authentication.
     *
     * @return {@code null}
     */
    @Override
    public @Nullable Auth auth() {
        return null;
    }

    /** Converts the template to and from its JSON object. */
    static final class TextCallTemplateSerializer implements Serializer<TextCallTemplate> {

        /** Creates the serializer; it is stateless. */
        TextCallTemplateSerializer() {
            // Nothing to initialize.
        }

        /**
         * Validates a JSON object. {@code file_path} is rejected with a pointer to the {@code file} protocol, because
         * the specification's protocol page still describes it while the API reference moved file reading to that
         * protocol; a non-null {@code auth} is rejected because the template cannot use one.
         */
        @Override
        public TextCallTemplate fromMap(MapReader map) {
            if (map.has("file_path")) {
                throw map.error("file_path", "is not supported by the text protocol, which reads only 'content';"
                        + " use call_template_type 'file' to read a manual from a file");
            }
            if (map.opt("auth") != null) {
                throw map.error("auth", "is not supported by the text protocol; use 'auth_tools' for the tools"
                        + " generated from an OpenAPI document");
            }
            String baseUrl = map.optString("base_url");
            if (baseUrl != null && baseUrl.isEmpty()) {
                throw map.error("base_url", "must not be empty");
            }
            return new TextCallTemplate(map.callTemplateName(), map.requireString("content"), baseUrl, map.optAuth(
                    "auth_tools"), map.allowedCommunicationProtocols());
        }

        @Override
        public Map<String, Object> toMap(TextCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("content", value.content());
            map.put("base_url", value.baseUrl());
            Auth authTools = value.authTools();
            map.put("auth_tools", authTools == null ? null : registry.authToMap(authTools));
            return map;
        }
    }
}
