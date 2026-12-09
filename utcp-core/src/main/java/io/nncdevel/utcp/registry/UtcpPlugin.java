package io.nncdevel.utcp.registry;

/**
 * Registers the types a module provides. Implementations are discovered with {@link java.util.ServiceLoader}; list them
 * in {@code META-INF/services/io.nncdevel.utcp.registry.UtcpPlugin}.
 */
public interface UtcpPlugin {

    /**
     * Registers this plugin's types.
     *
     * @param registry the registry to register into
     */
    void register(UtcpRegistry registry);
}
