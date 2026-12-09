package io.nncdevel.utcp.registry;

import java.util.List;
import java.util.Map;
import java.util.Set;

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
     * except for the fields named by {@link #explicitNullFields()}, and the registry adds the type field.
     *
     * @param value the value
     * @param registry the registry, for converting nested polymorphic values such as {@code auth}
     * @return the JSON object
     */
    Map<String, Object> toMap(T value, UtcpRegistry registry);

    /**
     * Returns the fields of the JSON object whose values the client takes literally: it neither substitutes variable
     * references in them nor reports them as required variables. A type declares a field here when its value is meant
     * for another interpreter that gives {@code $} its own meaning, such as the shell commands of the {@code cli}
     * protocol, where substituting values would also open an injection path.
     *
     * <p>
     * A path names a field by its keys separated by {@code .}; {@code []} after a key selects every element of the
     * array under that key. For example, {@code commands[].command} selects the {@code command} field of every element
     * of {@code commands}. Paths that do not match the object are ignored. Only call template serializers are asked.
     *
     * @return the paths; empty by default
     */
    default List<String> literalFieldPaths() {
        return List.of();
    }

    /**
     * Returns the top-level fields whose {@code null} value the registry keeps in the output of
     * {@link #toMap(Object, UtcpRegistry)}. A type declares a field here when an explicit {@code null} means something
     * other than an absent field, which falls back to a default; for example, {@code "response_byte_format": null}
     * selects raw bytes in the {@code tcp} and {@code udp} protocols, while an absent field selects UTF-8. Without the
     * declaration, the value would not survive a conversion to a map and back.
     *
     * @return the field names; empty by default
     */
    default Set<String> explicitNullFields() {
        return Set.of();
    }
}
