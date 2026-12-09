package io.nncdevel.utcp.file;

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
 * Call template of the {@code file} protocol: a file inside the client's root directory.
 *
 * <p>
 * Used as a manual call template, the file holds a UTCP manual or an OpenAPI document in JSON ({@code .json}) or YAML
 * ({@code .yaml}, {@code .yml}). Used as a tool call template, calling the tool returns the file's text. The template
 * never carries authentication of its own ({@link #auth()} is always {@code null}); {@code auth_tools} is applied to
 * the tools generated from an OpenAPI document.
 *
 * @param name the call template name; for a manual call template, the manual name
 * @param filePath the path of the file, absolute or relative to the client's root directory; must not be empty
 * @param authTools the authentication applied to tools generated from an OpenAPI document, or {@code null}
 * @param allowedCommunicationProtocols the protocol types the manual's tools may use, or {@code null} for only
 *     {@code file}
 * @since 0.1.0
 */
public record FileCallTemplate(String name, String filePath, @Nullable Auth authTools,
        @Nullable List<String> allowedCommunicationProtocols) implements CallTemplate {

    /** The value of {@code call_template_type} for this template. */
    public static final String TYPE = "file";

    /**
     * Validates and copies the components.
     *
     * @throws NullPointerException if {@code name} or {@code filePath} is {@code null}
     * @throws IllegalArgumentException if {@code filePath} is empty
     */
    public FileCallTemplate {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(filePath, "filePath");
        if (filePath.isEmpty()) {
            throw new IllegalArgumentException("filePath must not be empty");
        }
        allowedCommunicationProtocols = allowedCommunicationProtocols == null
                ? null
                : List.copyOf(allowedCommunicationProtocols);
    }

    /**
     * Creates a template with only a name and a file path.
     *
     * @param name the call template name; must not be {@code null}
     * @param filePath the path of the file; must not be {@code null} or empty
     */
    public FileCallTemplate(String name, String filePath) {
        this(name, filePath, null, null);
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    /**
     * Returns {@code null}: file call templates do not support authentication.
     *
     * @return {@code null}
     */
    @Override
    public @Nullable Auth auth() {
        return null;
    }

    /** Converts the template to and from its JSON object. */
    static final class FileCallTemplateSerializer implements Serializer<FileCallTemplate> {

        /** Creates the serializer; it is stateless. */
        FileCallTemplateSerializer() {
            // Nothing to initialize.
        }

        /** Validates a JSON object; a non-null {@code auth} is rejected because the template cannot use one. */
        @Override
        public FileCallTemplate fromMap(MapReader map) {
            if (map.opt("auth") != null) {
                throw map.error("auth", "is not supported by the file protocol; use 'auth_tools' for the tools"
                        + " generated from an OpenAPI document");
            }
            String filePath = map.requireString("file_path");
            if (filePath.isEmpty()) {
                throw map.error("file_path", "must not be empty");
            }
            return new FileCallTemplate(map.callTemplateName(), filePath, map.optAuth("auth_tools"), map
                    .allowedCommunicationProtocols());
        }

        @Override
        public Map<String, Object> toMap(FileCallTemplate value, UtcpRegistry registry) {
            Map<String, Object> map = registry.callTemplateBaseMap(value);
            map.put("file_path", value.filePath());
            Auth authTools = value.authTools();
            map.put("auth_tools", authTools == null ? null : registry.authToMap(authTools));
            return map;
        }
    }
}
