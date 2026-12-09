package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Builds the input schema of a tool and the argument mapping of its HTTP call template from the parameters and request
 * body of an operation.
 *
 * <p>
 * Every parameter becomes a property named after it. Header parameters are listed in {@code header_fields}; path and
 * query parameters need no mapping because the HTTP protocol fills {@code {name}} placeholders of the URL and sends the
 * remaining arguments as query parameters. The request body becomes one property, listed as {@code body_field}. OpenAPI
 * 2.0 form parameters are collected into that body object. Path, query and header parameters that share a name are
 * refused: the call template routes arguments by name only, so one argument cannot carry two values, and renaming
 * either property would change the placeholder, query parameter or header it fills.
 *
 * <p>
 * Cookie parameters are left out: the HTTP call template has no way to send an argument as a cookie, and an argument
 * not mapped elsewhere would be sent as a query parameter, which the API does not expect.
 */
final class RequestConverter {

    private static final String BODY = "body";

    private static final String BODY_ALTERNATIVE = "request_body";
    private static final String JSON = "application/json";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String MULTIPART = "multipart/form-data";
    private static final String DESCRIPTION = "description";
    private static final String PROPERTIES = "properties";
    private static final String REQUIRED = "required";
    private static final String TYPE = "type";
    private static final String EXAMPLE = "example";
    private static final String EXAMPLES = "examples";
    private static final String NAME = "name";
    private static final String IN = "in";
    private static final String SCHEMA = "schema";
    private static final String CONTENT = "content";
    private static final String PARAMETERS = "parameters";
    private static final String CONSUMES = "consumes";
    private static final Set<String> NON_SCHEMA_PARAMETER_FIELDS = Set.of(NAME, IN, REQUIRED, "allowEmptyValue",
            "collectionFormat", DESCRIPTION, SCHEMA, CONTENT, "style", "explode", "allowReserved", "deprecated",
            EXAMPLE, EXAMPLES);

    /**
     * The result of mapping one operation.
     *
     * @param inputs the input schema of the tool
     * @param headerFields the arguments sent as headers; empty when none
     * @param bodyField the argument sent as the request body, or {@code null} when the operation has no body
     * @param contentType the media type of the request body, or {@code null} when the operation has no body
     */
    record ArgumentMapping(Map<String, Object> inputs, List<String> headerFields, @Nullable String bodyField,
            @Nullable String contentType) {
    }

    private RequestConverter() {
        throw new AssertionError("No instances");
    }

    /**
     * Maps a resolved operation.
     *
     * @param pathItem the resolved path item, whose {@code parameters} apply to every operation of the path
     * @param operation the resolved operation, whose parameters override path parameters with the same name and
     *     location
     * @param defaultConsumes the document-level {@code consumes} of OpenAPI 2.0; empty for 3.x
     * @param toolName the name of the tool, for error messages
     * @return the mapping
     * @throws UtcpSerializerValidationException if a path, query or header parameter shares its name with another one
     */
    static ArgumentMapping convert(Map<?, ?> pathItem, Map<?, ?> operation, List<String> defaultConsumes,
            String toolName) {
        Map<String, Map<?, ?>> parameters = new LinkedHashMap<>();
        for (Object parameter : NodeUtils.list(pathItem.get(PARAMETERS))) {
            putParameter(parameters, NodeUtils.object(parameter));
        }
        for (Object parameter : NodeUtils.list(operation.get(PARAMETERS))) {
            putParameter(parameters, NodeUtils.object(parameter));
        }
        String bodyField = BODY;
        if (parameters.values().stream().anyMatch(p -> BODY.equals(p.get(NAME)))) {
            bodyField = BODY_ALTERNATIVE;
        }
        List<String> consumes = consumes(operation, defaultConsumes);

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        List<String> headerFields = new ArrayList<>();
        Map<String, Object> formProperties = new LinkedHashMap<>();
        List<String> formRequired = new ArrayList<>();
        Map<String, String> locationsByName = new LinkedHashMap<>();
        Body body = null;
        for (Map<?, ?> parameter : parameters.values()) {
            String name = String.valueOf(parameter.get(NAME));
            String in = String.valueOf(parameter.get(IN));
            boolean isRequired = "path".equals(in) || Boolean.TRUE.equals(parameter.get(REQUIRED));
            switch (in) {
                case "body" -> body = new Body(withDescription(schemaWithExamples(parameter.get(SCHEMA),
                        parameter), parameter.get(DESCRIPTION)), isRequired, preferredMediaType(consumes, JSON));
                case "formData" -> addProperty(formProperties, formRequired, name, parameterSchema(parameter),
                        isRequired);
                case "cookie" -> {
                    // Not expressible in the HTTP call template; see the class documentation.
                }
                case "header" -> {
                    requireUniqueName(locationsByName, name, in, toolName);
                    headerFields.add(name);
                    addProperty(properties, required, name, parameterSchema(parameter), isRequired);
                }
                default -> {
                    requireUniqueName(locationsByName, name, in, toolName);
                    addProperty(properties, required, name, parameterSchema(parameter), isRequired);
                }
            }
        }
        if (body == null && !formProperties.isEmpty()) {
            body = new Body(objectSchema(formProperties, formRequired), !formRequired.isEmpty(),
                    formMediaType(consumes, formProperties));
        }
        if (body == null) {
            body = requestBody(operation);
        }
        if (body == null) {
            return new ArgumentMapping(objectSchema(properties, required), headerFields, null, null);
        }
        addProperty(properties, required, bodyField, body.schema(), body.required());
        return new ArgumentMapping(objectSchema(properties, required), headerFields, bodyField, body.contentType());
    }

    private record Body(Map<String, Object> schema, boolean required, @Nullable String contentType) {
    }

    private static @Nullable Body requestBody(Map<?, ?> operation) {
        Map<?, ?> requestBody = NodeUtils.object(operation.get("requestBody"));
        Map<?, ?> content = NodeUtils.object(requestBody.get(CONTENT));
        List<String> mediaTypes = new ArrayList<>();
        content.keySet().forEach(k -> mediaTypes.add(String.valueOf(k)));
        String mediaType = preferredMediaType(mediaTypes, null);
        if (mediaType == null) {
            return null;
        }
        Map<?, ?> mediaTypeObject = NodeUtils.object(content.get(mediaType));
        Map<String, Object> schema = withDescription(schemaWithExamples(mediaTypeObject.get(SCHEMA),
                mediaTypeObject), requestBody.get(DESCRIPTION));
        String bodyMediaType = mediaType;
        if (mediaType.contains("*")) {
            bodyMediaType = JSON;
        }
        return new Body(schema, Boolean.TRUE.equals(requestBody.get(REQUIRED)), bodyMediaType);
    }

    /**
     * Returns the JSON media type of a {@code content} map, preferring {@code application/json} over other JSON types
     * such as {@code application/problem+json}.
     *
     * @param mediaTypes the media type names
     * @return the chosen media type, or {@code null} when none is JSON
     */
    static @Nullable String jsonMediaType(Iterable<String> mediaTypes) {
        String other = null;
        for (String mediaType : mediaTypes) {
            String essence = mediaType;
            int semicolon = mediaType.indexOf(';');
            if (semicolon >= 0) {
                essence = mediaType.substring(0, semicolon);
            }
            essence = essence.trim();
            if (essence.equalsIgnoreCase(JSON)) {
                return mediaType;
            }
            if (other == null && essence.toLowerCase(Locale.ROOT).endsWith("+json")) {
                other = mediaType;
            }
        }
        return other;
    }

    private static void requireUniqueName(Map<String, String> locationsByName, String name, String in,
            String toolName) {
        String previous = locationsByName.putIfAbsent(name, in);
        if (previous != null) {
            throw new UtcpSerializerValidationException("The OpenAPI operation of tool '" + toolName
                    + "' has a parameter '" + name + "' both in " + previous + " and in " + in
                    + "; the HTTP call template routes arguments by name and cannot send both");
        }
    }

    private static void putParameter(Map<String, Map<?, ?>> parameters, Map<?, ?> parameter) {
        Object name = parameter.get(NAME);
        Object in = parameter.get(IN);
        if (name instanceof String && in instanceof String) {
            parameters.put(in + ":" + name, parameter);
        }
    }

    private static Map<String, Object> parameterSchema(Map<?, ?> parameter) {
        Map<String, Object> schema;
        if (parameter.containsKey(SCHEMA)) {
            schema = schemaWithExamples(parameter.get(SCHEMA), parameter);
        } else if (parameter.containsKey(CONTENT)) {
            // OpenAPI 3.x allows exactly one media type in a parameter's content.
            Map<?, ?> content = NodeUtils.object(parameter.get(CONTENT));
            Map<?, ?> mediaTypeObject = Map.of();
            if (!content.isEmpty()) {
                mediaTypeObject = NodeUtils.object(content.values().iterator().next());
            }
            schema = schemaWithExamples(mediaTypeObject.get(SCHEMA), parameter, mediaTypeObject);
        } else {
            // OpenAPI 2.0 describes non-body parameters with JSON Schema keywords on the parameter itself.
            schema = NodeUtils.copy(parameter);
            schema.keySet().removeAll(NON_SCHEMA_PARAMETER_FIELDS);
            addExamples(schema, List.of(parameter));
        }
        return withDescription(schema, parameter.get(DESCRIPTION));
    }

    /**
     * Copies a schema and gathers the example values of the parameter or media type that holds it, and of the schema
     * itself, into the JSON Schema keyword {@code examples}.
     */
    private static Map<String, Object> schemaWithExamples(@Nullable Object schemaNode, Map<?, ?>... holders) {
        Map<String, Object> schema = NodeUtils.copy(schemaNode);
        List<Map<?, ?>> sources = new ArrayList<>(List.of(holders));
        sources.add(NodeUtils.object(schemaNode));
        addExamples(schema, sources);
        return schema;
    }

    /**
     * Replaces the OpenAPI keyword {@code example} of a schema with the JSON Schema keyword {@code examples}, holding
     * every distinct inline example of the sources in order. {@code externalValue} examples are skipped because their
     * value is not in the document.
     */
    private static void addExamples(Map<String, Object> schema, List<Map<?, ?>> sources) {
        List<Object> examples = new ArrayList<>();
        for (Map<?, ?> source : sources) {
            addExample(examples, source.get(EXAMPLE));
            Object multiple = source.get(EXAMPLES);
            if (multiple instanceof List<?> values) {
                // JSON Schema and OpenAPI 3.1 schemas list the values directly.
                values.forEach(value -> addExample(examples, value));
            } else if (multiple instanceof Map<?, ?> named) {
                // Parameters and media types map names to Example Objects, whose inline value is in "value".
                named.values().forEach(example -> addExample(examples, NodeUtils.object(example).get("value")));
            }
        }
        schema.remove(EXAMPLE);
        if (!examples.isEmpty()) {
            schema.put(EXAMPLES, examples);
        }
    }

    private static void addExample(List<Object> examples, @Nullable Object value) {
        // Equality of the parsed values is type-aware (1, 1.0 and true differ) and ignores the order of object keys.
        if (value != null && !examples.contains(value)) {
            examples.add(value);
        }
    }

    private static Map<String, Object> withDescription(Map<String, Object> schema, @Nullable Object description) {
        if (description instanceof String text && !text.isEmpty()) {
            schema.put(DESCRIPTION, text);
        }
        return schema;
    }

    private static void addProperty(Map<String, Object> properties, List<String> required, String name,
            Map<String, Object> schema, boolean isRequired) {
        properties.put(name, schema);
        if (isRequired && !required.contains(name)) {
            required.add(name);
        }
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put(TYPE, "object");
        schema.put(PROPERTIES, properties);
        if (!required.isEmpty()) {
            schema.put(REQUIRED, required);
        }
        return schema;
    }

    private static List<String> consumes(Map<?, ?> operation, List<String> defaultConsumes) {
        if (operation.containsKey(CONSUMES)) {
            return NodeUtils.strings(operation.get(CONSUMES));
        }
        return defaultConsumes;
    }

    private static @Nullable String preferredMediaType(List<String> mediaTypes, @Nullable String fallback) {
        String json = jsonMediaType(mediaTypes);
        if (json != null) {
            return json;
        }
        if (mediaTypes.isEmpty()) {
            return fallback;
        }
        return mediaTypes.get(0);
    }

    private static String formMediaType(List<String> consumes, Map<String, Object> formProperties) {
        boolean hasFile = formProperties.values().stream().anyMatch(p -> "file".equals(NodeUtils.object(p).get(TYPE)));
        if (consumes.contains(MULTIPART) && (hasFile || !consumes.contains(FORM))) {
            return MULTIPART;
        }
        if (hasFile) {
            return MULTIPART;
        }
        return FORM;
    }
}
