package io.nncdevel.utcp.json;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.api.LoadSettingsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * {@link JsonCodec} backed by Jackson, with read limits for untrusted documents such as manuals fetched over the
 * network.
 *
 * <p>
 * The limits apply to both formats: the maximum nesting depth and the maximum string length are Jackson stream read
 * constraints, and the maximum document length bounds JSON input in characters and YAML input in code points. Without
 * an explicit document length, JSON input is unbounded (the Jackson default) and YAML input keeps the SnakeYAML Engine
 * default code point limit, which also protects against oversized documents. Jackson does not expand YAML aliases: an
 * alias is read as the name of its anchor, so an alias bomb cannot make a document grow. Each instance creates its
 * mappers once and holds no other state, so an instance is safe for concurrent use.
 */
public final class JacksonJsonCodec implements JsonCodec {

    /** The default maximum nesting depth of objects and arrays. */
    public static final int DEFAULT_MAX_NESTING_DEPTH = StreamReadConstraints.DEFAULT_MAX_DEPTH;
    /** The default maximum length of a single string value, in characters. */
    public static final int DEFAULT_MAX_STRING_LENGTH = StreamReadConstraints.DEFAULT_MAX_STRING_LEN;

    private final ObjectMapper json;
    private final ObjectMapper yaml;

    private JacksonJsonCodec(Builder builder) {
        StreamReadConstraints.Builder constraints = StreamReadConstraints.builder().maxNestingDepth(
                builder.maxNestingDepth).maxStringLength(builder.maxStringLength);
        if (builder.maxDocumentLength > 0) {
            constraints.maxDocumentLength(builder.maxDocumentLength);
        }
        StreamReadConstraints readConstraints = constraints.build();
        this.json = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(readConstraints).build()).build();
        LoadSettingsBuilder loadSettings = LoadSettings.builder();
        if (builder.maxDocumentLength > 0) {
            loadSettings.setCodePointLimit((int) Math.min(builder.maxDocumentLength, Integer.MAX_VALUE));
        }
        this.yaml = YAMLMapper.builder(YAMLFactory.builder().streamReadConstraints(readConstraints).loadSettings(
                loadSettings.build()).build()).build();
    }

    /**
     * Creates a codec with the default limits.
     *
     * @return the codec
     */
    public static JacksonJsonCodec create() {
        return builder().build();
    }

    /**
     * Returns a builder initialized with the default limits.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public @Nullable Object parseJson(String text) {
        try {
            return json.readValue(text, Object.class);
        } catch (JacksonException e) {
            throw new UtcpSerializerValidationException("Invalid JSON: " + e.getOriginalMessage(), e);
        }
    }

    @Override
    public @Nullable Object parseYaml(String text) {
        try {
            return yaml.readValue(text, Object.class);
        } catch (JacksonException e) {
            throw new UtcpSerializerValidationException("Invalid YAML: " + e.getOriginalMessage(), e);
        }
    }

    @Override
    public Map<String, Object> parseJsonObject(String text) {
        return requireObject(parseJson(text), "JSON");
    }

    @Override
    public Map<String, Object> parseYamlObject(String text) {
        return requireObject(parseYaml(text), "YAML");
    }

    @Override
    public String writeJson(@Nullable Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JacksonException e) {
            throw new UtcpSerializerValidationException("Cannot write JSON: " + e.getOriginalMessage(), e);
        }
    }

    @Override
    public String writeJsonPretty(@Nullable Object value) {
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JacksonException e) {
            throw new UtcpSerializerValidationException("Cannot write JSON: " + e.getOriginalMessage(), e);
        }
    }

    private static Map<String, Object> requireObject(@Nullable Object value, String format) {
        if (value instanceof Map<?, ?> map) {
            // Copied rather than cast: YAML mapping keys may be numbers or booleans, and JSON objects need string keys.
            Map<String, Object> object = new LinkedHashMap<>();
            map.forEach((k, v) -> object.put(String.valueOf(k), v));
            return object;
        }
        throw new UtcpSerializerValidationException("The " + format + " document must be an object");
    }

    /** Builder of {@link JacksonJsonCodec} that sets the read limits. */
    public static final class Builder {

        private int maxNestingDepth = DEFAULT_MAX_NESTING_DEPTH;
        private int maxStringLength = DEFAULT_MAX_STRING_LENGTH;
        private long maxDocumentLength;

        private Builder() {
        }

        /**
         * Sets the maximum nesting depth of objects and arrays.
         *
         * @param depth the depth; must be positive
         * @return this builder
         * @throws IllegalArgumentException if the depth is not positive
         */
        public Builder maxNestingDepth(int depth) {
            if (depth <= 0) {
                throw new IllegalArgumentException("maxNestingDepth must be positive: " + depth);
            }
            this.maxNestingDepth = depth;
            return this;
        }

        /**
         * Sets the maximum length of a single string value, in characters.
         *
         * @param length the length; must be positive
         * @return this builder
         * @throws IllegalArgumentException if the length is not positive
         */
        public Builder maxStringLength(int length) {
            if (length <= 0) {
                throw new IllegalArgumentException("maxStringLength must be positive: " + length);
            }
            this.maxStringLength = length;
            return this;
        }

        /**
         * Sets the maximum length of a whole document: characters for JSON, code points for YAML (capped at
         * {@link Integer#MAX_VALUE}).
         *
         * @param length the length; must be positive
         * @return this builder
         * @throws IllegalArgumentException if the length is not positive
         */
        public Builder maxDocumentLength(long length) {
            if (length <= 0) {
                throw new IllegalArgumentException("maxDocumentLength must be positive: " + length);
            }
            this.maxDocumentLength = length;
            return this;
        }

        /**
         * Builds the codec.
         *
         * @return the codec
         */
        public JacksonJsonCodec build() {
            return new JacksonJsonCodec(this);
        }
    }
}
