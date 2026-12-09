package io.nncdevel.utcp.registry;

/**
 * Creates a configured component, such as a tool repository, from its JSON object representation.
 *
 * @param <T> the component type
 */
@FunctionalInterface
public interface ComponentFactory<T> {

    /**
     * Creates the component.
     *
     * @param config the configuration with validation helpers
     * @return the component
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the configuration is invalid
     */
    T create(MapReader config);
}
