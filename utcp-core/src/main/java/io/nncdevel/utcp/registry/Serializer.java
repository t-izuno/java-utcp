package io.nncdevel.utcp.registry;

import java.util.Map;

/**
 * Converts one type of the UTCP data model to and from its JSON object representation.
 *
 * @param <T> the converted type
 */
public interface Serializer<T> {

    /**
     * Validates a JSON object and converts it.
     *
     * @param map the JSON object with validation helpers
     * @return the converted value
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the object is invalid
     */
    T fromMap(MapReader map);

    /**
     * Converts a value to its JSON object representation. Entries with {@code null} values are dropped by the registry,
     * and the registry adds the type field.
     *
     * @param value the value
     * @param registry the registry, for converting nested polymorphic values such as {@code auth}
     * @return the JSON object
     */
    Map<String, Object> toMap(T value, UtcpRegistry registry);
}
