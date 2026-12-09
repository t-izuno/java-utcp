package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Reads client configuration files.
 *
 * <p>
 * A file whose name ends with {@code .yaml} or {@code .yml} (in any letter case) is read as YAML, every other file as
 * JSON, as the configuration format is chosen by extension rather than by sniffing the content. Files are decoded as
 * UTF-8 and parsed with the registry's {@link io.nncdevel.utcp.json.JsonCodec}, so the codec's read limits apply.
 */
public final class ClientConfigFiles {

    private ClientConfigFiles() {
    }

    /**
     * Reads a configuration file.
     *
     * @param file the file; a relative path is resolved against the working directory
     * @param registry converts the document and supplies the JSON codec
     * @return the configuration
     * @throws UtcpException if the file cannot be read
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the document is invalid
     */
    public static UtcpClientConfig read(Path file, UtcpRegistry registry) {
        String content;
        try {
            content = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UtcpException("Failed to read the client configuration file " + file, e);
        }
        if (isYaml(file)) {
            return registry.configFromMap(registry.jsonCodec().parseYamlObject(content));
        }
        return registry.configFromMap(registry.jsonCodec().parseJsonObject(content));
    }

    private static boolean isYaml(Path file) {
        Path name = file.getFileName();
        if (name == null) {
            return false;
        }
        String lower = name.toString().toLowerCase(Locale.ROOT);
        return lower.endsWith(".yaml") || lower.endsWith(".yml");
    }
}
