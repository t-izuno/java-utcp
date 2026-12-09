package io.nncdevel.utcp.json;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Parses and writes JSON and YAML as plain Java values.
 *
 * <p>
 * Values are {@link Map}, {@link java.util.List}, {@link String}, {@link Number}, {@link Boolean} and {@code null}, so
 * that callers do not depend on a JSON library. Implementations are safe for concurrent use. Obtain the codec of a
 * client from {@code UtcpRegistry#jsonCodec()} so that every component reads documents with the same limits.
 */
public interface JsonCodec {

    /**
     * Parses a JSON document.
     *
     * @param json the document
     * @return the value
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the document is not valid JSON or exceeds
     *     a read limit
     */
    @Nullable
    Object parseJson(String json);

    /**
     * Parses a YAML document. JSON is valid YAML, so this also accepts JSON.
     *
     * @param yaml the document
     * @return the value
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the document is not valid YAML or exceeds
     *     a read limit
     */
    @Nullable
    Object parseYaml(String yaml);

    /**
     * Parses a JSON document whose top level is an object.
     *
     * @param json the document
     * @return the object
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the document is invalid or not an object
     */
    Map<String, Object> parseJsonObject(String json);

    /**
     * Parses a YAML document whose top level is a mapping.
     *
     * @param yaml the document
     * @return the object
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the document is invalid or not a mapping
     */
    Map<String, Object> parseYamlObject(String yaml);

    /**
     * Writes a value as compact JSON.
     *
     * @param value the value
     * @return the JSON text
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the value cannot be written as JSON
     */
    String writeJson(@Nullable Object value);

    /**
     * Writes a value as indented JSON.
     *
     * @param value the value
     * @return the JSON text
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if the value cannot be written as JSON
     */
    String writeJsonPretty(@Nullable Object value);
}
