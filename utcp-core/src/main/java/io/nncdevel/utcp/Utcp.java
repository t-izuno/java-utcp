package io.nncdevel.utcp;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.impl.ClientConfigFiles;
import io.nncdevel.utcp.impl.UtcpClientImpl;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.nio.file.Path;
import java.util.Map;

/**
 * Creates UTCP clients.
 *
 * <p>
 * Every factory registers the manuals of the configuration's {@code manual_call_templates} before returning. When one
 * of them fails with an exception, the manuals registered so far are deregistered, the protocols created for the client
 * are closed, and the exception is rethrown, so a failed call leaves no connections or processes behind. The methods
 * without a registry argument use {@link UtcpRegistry#defaultRegistry()}, which contains every plugin on the class
 * path.
 */
public final class Utcp {

    private Utcp() {
    }

    /**
     * Creates a client with the default registry.
     *
     * @param rootDir the directory that relative paths in the configuration, such as dotenv files, are resolved against
     * @param config the configuration
     * @return the client
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable in the configuration or in a
     *     manual call template cannot be resolved
     * @throws IllegalArgumentException if two manuals have the same name or a manual uses an unknown protocol
     */
    public static UtcpClient createClient(Path rootDir, UtcpClientConfig config) {
        return createClient(rootDir, config, UtcpRegistry.defaultRegistry());
    }

    /**
     * Creates a client with the given registry.
     *
     * @param rootDir the directory that relative paths in the configuration, such as dotenv files, are resolved against
     * @param config the configuration
     * @param registry provides the protocols, components and JSON codec
     * @return the client
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if a configured component type is unknown or
     *     its options are invalid
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable in the configuration or in a
     *     manual call template cannot be resolved
     * @throws IllegalArgumentException if two manuals have the same name or a manual uses an unknown protocol
     */
    public static UtcpClient createClient(Path rootDir, UtcpClientConfig config, UtcpRegistry registry) {
        return UtcpClientImpl.create(rootDir, config, registry);
    }

    /**
     * Creates a client with the default registry from the JSON object form of a configuration.
     *
     * @param rootDir the directory that relative paths in the configuration, such as dotenv files, are resolved against
     * @param config the configuration as a JSON object, for example parsed from a file
     * @return the client
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the configuration is invalid
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable cannot be resolved
     * @throws IllegalArgumentException if two manuals have the same name or a manual uses an unknown protocol
     */
    public static UtcpClient createClient(Path rootDir, Map<String, ?> config) {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        return createClient(rootDir, registry.configFromMap(config), registry);
    }

    /**
     * Creates a client with the default registry from a configuration file. A file whose name ends with {@code .yaml}
     * or {@code .yml} is read as YAML, any other file as JSON.
     *
     * @param rootDir the directory that relative paths in the configuration, such as dotenv files, are resolved against
     * @param configFile the configuration file; a relative path is resolved against the working directory, not
     *     {@code rootDir}
     * @return the client
     * @throws io.nncdevel.utcp.exception.UtcpException if the file cannot be read
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the file is not a valid configuration
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable cannot be resolved
     * @throws IllegalArgumentException if two manuals have the same name or a manual uses an unknown protocol
     */
    public static UtcpClient createClient(Path rootDir, Path configFile) {
        UtcpRegistry registry = UtcpRegistry.defaultRegistry();
        return createClient(rootDir, ClientConfigFiles.read(configFile, registry), registry);
    }
}
