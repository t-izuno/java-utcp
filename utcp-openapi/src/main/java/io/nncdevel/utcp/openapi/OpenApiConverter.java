package io.nncdevel.utcp.openapi;

import io.nncdevel.utcp.data.JsonSchema;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Converts an OpenAPI 2.0 (Swagger) or 3.x document into a UTCP manual.
 *
 * <p>
 * Each operation with the method GET, POST, PUT, DELETE or PATCH becomes a tool whose {@code tool_call_template} is an
 * {@code http} call template; other methods cannot be expressed by that template and are skipped. The call template is
 * built as a JSON object and converted through {@link UtcpRegistry#callTemplateFromMap(Map)}, so the registry must know
 * the {@code http} call template type and the core authentication types.
 *
 * <ul>
 * <li>Tool name: {@code operationId}, or the lower-case method and the path joined with {@code _} when it is absent
 * ({@code GET /users/{id}} becomes {@code get_users_id}).</li>
 * <li>Description: {@code summary}, else {@code description}, else empty. Tags: the operation's {@code tags}.</li>
 * <li>Inputs: one property per path, query and header parameter, plus one property for the request body ({@code body},
 * or {@code request_body} when a parameter is already named {@code body}). Header parameters are listed in
 * {@code header_fields}, the body property in {@code body_field}, and its media type in {@code content_type}, JSON
 * preferred. OpenAPI 2.0 form parameters become the properties of the body object. Cookie parameters are left out
 * because the HTTP call template cannot send an argument as a cookie. Local {@code $ref}s are inlined; a reference that
 * closes a cycle is kept as {@code $ref}. The {@code example} and {@code examples} values of a parameter, its media
 * type and its schema become the {@code examples} array of the property, without duplicates.</li>
 * <li>Outputs: the JSON schema of the lowest explicit 2xx response, else of the {@code 2XX} range; empty when there is
 * none or it has no JSON content.</li>
 * <li>URL: the base URL from {@code servers} (3.x, with variables set to their defaults) or {@code host},
 * {@code basePath} and {@code schemes} (2.0), or the {@linkplain Builder#baseUrl(String) base URL override} when set,
 * followed by the path template, whose {@code {name}} placeholders the HTTP protocol fills from the arguments.</li>
 * <li>Authentication: {@code apiKey} becomes {@code api_key}; HTTP basic becomes {@code basic}; HTTP bearer becomes
 * {@code api_key} in the {@code Authorization} header with the value {@code Bearer ${API_KEY}}; OAuth2 client
 * credentials becomes {@code oauth2}. Credentials are variable references ({@code ${API_KEY}}, {@code ${USERNAME}},
 * {@code ${PASSWORD}}, {@code ${CLIENT_ID}}, {@code ${CLIENT_SECRET}}), suffixed with the scheme name when the document
 * defines several schemes of the same kind.</li>
 * </ul>
 *
 * <p>
 * Instances are immutable and may be used from several threads; each {@link #convert()} call works on its own state.
 *
 * @since 0.1.0
 */
public final class OpenApiConverter {

    private static final Set<String> SUPPORTED_METHODS = Set.of("get", "put", "post", "delete", "patch");
    private static final String SERVERS = "servers";

    private final Map<String, ?> document;
    private final UtcpRegistry registry;
    private final @Nullable URI specUrl;
    private final @Nullable String baseUrl;
    private final @Nullable String callTemplateName;
    private final @Nullable Auth authTools;

    private OpenApiConverter(Builder builder) {
        this.document = builder.document;
        this.registry = builder.registry;
        this.specUrl = builder.specUrl;
        this.baseUrl = builder.baseUrl;
        this.callTemplateName = builder.callTemplateName;
        this.authTools = builder.authTools;
    }

    /**
     * Starts building a converter.
     *
     * @param document the parsed OpenAPI document, as returned by the JSON or YAML parser of the core; must not be
     *     {@code null}
     * @param registry the registry that converts the generated call templates and authentication objects; must know the
     *     {@code http} call template type and must not be {@code null}
     * @return a builder with no specification URL, call template name or tool authentication set
     * @throws NullPointerException if {@code document} or {@code registry} is {@code null}
     */
    public static Builder builder(Map<String, ?> document, UtcpRegistry registry) {
        return new Builder(document, registry);
    }

    /**
     * Tests whether a parsed document is an OpenAPI or Swagger document, that is, whether it has the top-level field
     * {@code openapi} (3.x) or {@code swagger} (2.0).
     *
     * @param document the parsed document; must not be {@code null}
     * @return {@code true} if the document is an OpenAPI or Swagger document
     */
    public static boolean isOpenApiDocument(Map<String, ?> document) {
        return document.containsKey("openapi") || document.containsKey("swagger");
    }

    /**
     * Converts the document into a manual.
     *
     * <p>
     * The manual's {@code manual_version} is the document's {@code info.version} when present. A document with the
     * field {@code swagger} is read as OpenAPI 2.0; any other document as OpenAPI 3.x.
     *
     * @return the manual with one tool per supported operation, in document order
     * @throws UtcpSerializerValidationException if a local {@code $ref} points to nothing, a URL cannot be resolved, or
     *     the registry rejects a generated call template
     */
    public UtcpManual convert() {
        boolean swagger2 = document.containsKey("swagger");
        RefResolver resolver = new RefResolver(document);
        Map<?, ?> schemes = securitySchemes(resolver, swagger2);
        ServerUrlConverter serverUrls = new ServerUrlConverter(specUrl);
        List<String> defaultConsumes = List.of();
        if (swagger2) {
            defaultConsumes = NodeUtils.strings(document.get("consumes"));
        }
        String swagger2BaseUrl = "";
        if (swagger2 && baseUrl == null) {
            swagger2BaseUrl = serverUrls.swagger2(document);
        }
        Conversion conversion = new Conversion(swagger2, serverUrls,
                new SecuritySchemeConverter(schemes, NodeUtils.list(document.get("security")), authTools),
                defaultConsumes, swagger2BaseUrl, templateName());

        List<Tool> tools = new ArrayList<>();
        for (Map.Entry<?, ?> pathEntry : NodeUtils.object(document.get("paths")).entrySet()) {
            addTools(tools, conversion, String.valueOf(pathEntry.getKey()), resolver.resolveObject(pathEntry
                    .getValue()));
        }
        String manualVersion = NodeUtils.nonEmptyString(NodeUtils.object(document.get("info")).get("version"));
        return new UtcpManual(UtcpVersion.SPEC_VERSION, Objects.requireNonNullElse(manualVersion,
                UtcpManual.DEFAULT_MANUAL_VERSION), tools);
    }

    private Map<?, ?> securitySchemes(RefResolver resolver, boolean swagger2) {
        if (swagger2) {
            return resolver.resolveObject(document.get("securityDefinitions"));
        }
        return resolver.resolveObject(NodeUtils.object(document.get("components")).get("securitySchemes"));
    }

    /** Settings shared by every operation of one conversion. */
    private record Conversion(boolean swagger2, ServerUrlConverter serverUrls, SecuritySchemeConverter security,
            List<String> defaultConsumes, String swagger2BaseUrl, String templateName) {
    }

    private void addTools(List<Tool> tools, Conversion conversion, String path, Map<String, Object> pathItem) {
        for (Map.Entry<String, Object> operationEntry : pathItem.entrySet()) {
            String method = operationEntry.getKey().toLowerCase(Locale.ROOT);
            if (SUPPORTED_METHODS.contains(method)) {
                tools.add(toTool(conversion, path, pathItem, method, NodeUtils.object(operationEntry.getValue())));
            }
        }
    }

    private Tool toTool(Conversion conversion, String path, Map<?, ?> pathItem, String method, Map<?, ?> operation) {
        // The document's base URL is not computed at all when overridden, so an unusable server URL that the override
        // replaces does not fail the conversion.
        String operationBaseUrl;
        if (baseUrl != null) {
            operationBaseUrl = baseUrl;
        } else if (conversion.swagger2()) {
            operationBaseUrl = conversion.swagger2BaseUrl();
        } else {
            operationBaseUrl = conversion.serverUrls().openApi3(NodeUtils.list(operation.get(SERVERS)), NodeUtils
                    .list(pathItem.get(SERVERS)), NodeUtils.list(document.get(SERVERS)));
        }
        RequestConverter.ArgumentMapping mapping = RequestConverter.convert(pathItem, operation, conversion
                .defaultConsumes());
        Map<String, Object> callTemplate = callTemplate(conversion.templateName(), method, operationBaseUrl + path,
                mapping, conversion.security().authFor(operation, operationBaseUrl));
        return new Tool(toolName(operation, method, path), description(operation), JsonSchema.of(mapping.inputs()),
                outputs(operation), NodeUtils.strings(operation.get("tags")), null, registry.callTemplateFromMap(
                        callTemplate));
    }

    private Map<String, Object> callTemplate(String name, String method, String url,
            RequestConverter.ArgumentMapping mapping, @Nullable Auth auth) {
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("name", name);
        template.put("call_template_type", "http");
        template.put("http_method", method.toUpperCase(Locale.ROOT));
        template.put("url", url);
        if (mapping.contentType() != null) {
            template.put("content_type", mapping.contentType());
        }
        if (mapping.bodyField() != null) {
            template.put("body_field", mapping.bodyField());
        }
        if (!mapping.headerFields().isEmpty()) {
            template.put("header_fields", mapping.headerFields());
        }
        if (auth != null) {
            template.put("auth", registry.authToMap(auth));
        }
        return template;
    }

    private String templateName() {
        if (callTemplateName != null) {
            return callTemplateName;
        }
        String title = NodeUtils.nonEmptyString(NodeUtils.object(document.get("info")).get("title"));
        // One name for every tool of the manual, normalized the same way the client normalizes manual names. Leaving
        // the name out would make the call template serializer pick a different random name for each tool.
        if (title == null) {
            return "openapi_" + UUID.randomUUID().toString().replace("-", "");
        }
        return TextUtils.replaceNonWordCodePoints(title);
    }

    private static String toolName(Map<?, ?> operation, String method, String path) {
        String operationId = NodeUtils.nonEmptyString(operation.get("operationId"));
        if (operationId != null) {
            return operationId;
        }
        String pathPart = TextUtils.trimUnderscores(TextUtils.replaceNonAlphanumericRuns(path));
        if (pathPart.isEmpty()) {
            return method;
        }
        return method + "_" + pathPart;
    }

    private static String description(Map<?, ?> operation) {
        String summary = NodeUtils.nonEmptyString(operation.get("summary"));
        if (summary != null) {
            return summary;
        }
        return Objects.requireNonNullElse(NodeUtils.string(operation.get("description")), "");
    }

    private static JsonSchema outputs(Map<?, ?> operation) {
        Map<?, ?> response = successResponse(NodeUtils.object(operation.get("responses")));
        if (!response.containsKey("content")) {
            // OpenAPI 2.0 puts the schema on the response; its media type comes from produces, JSON in practice.
            return JsonSchema.of(NodeUtils.copy(response.get("schema")));
        }
        Map<?, ?> content = NodeUtils.object(response.get("content"));
        List<String> mediaTypes = new ArrayList<>();
        content.keySet().forEach(k -> mediaTypes.add(String.valueOf(k)));
        String json = RequestConverter.jsonMediaType(mediaTypes);
        if (json == null) {
            return JsonSchema.empty();
        }
        return JsonSchema.of(NodeUtils.copy(NodeUtils.object(content.get(json)).get("schema")));
    }

    private static Map<?, ?> successResponse(Map<?, ?> responses) {
        // The default response is not used: it also covers errors, so its schema is not the result of a success.
        TreeSet<String> explicitCodes = new TreeSet<>();
        for (Object code : responses.keySet()) {
            String text = String.valueOf(code);
            if (TextUtils.isSuccessStatusCode(text)) {
                explicitCodes.add(text);
            }
        }
        return NodeUtils.object(responses.get(explicitCodes.stream().findFirst().orElse("2XX")));
    }

    /**
     * Collects the options of an {@link OpenApiConverter}. A builder is not thread-safe.
     *
     * @since 0.1.0
     */
    public static final class Builder {

        private final Map<String, ?> document;
        private final UtcpRegistry registry;
        private @Nullable URI specUrl;
        private @Nullable String baseUrl;
        private @Nullable String callTemplateName;
        private @Nullable Auth authTools;

        private Builder(Map<String, ?> document, UtcpRegistry registry) {
            this.document = Objects.requireNonNull(document, "document");
            this.registry = Objects.requireNonNull(registry, "registry");
        }

        /**
         * Sets the URL the document was read from. Relative server URLs, a missing OpenAPI 2.0 host or scheme, and
         * relative OAuth2 token URLs are resolved against it.
         *
         * @param url the absolute URL, or {@code null} when the document did not come from a URL
         * @return this builder
         * @throws IllegalArgumentException if {@code url} is not an absolute URI
         */
        public Builder specUrl(@Nullable String url) {
            if (url == null) {
                this.specUrl = null;
                return this;
            }
            URI uri = URI.create(url);
            if (!uri.isAbsolute()) {
                throw new IllegalArgumentException("The specification URL must be absolute: " + url);
            }
            this.specUrl = uri;
            return this;
        }

        /**
         * Sets the base URL of every operation, in place of the base URL the document declares. The API reference of
         * the specification defines it as an override for all endpoints: it replaces the {@code servers} of OpenAPI 3.x
         * at every level, absolute server URLs included, and the {@code host}, {@code basePath} and {@code schemes} of
         * OpenAPI 2.0. The operation's path template is appended to it, and relative OAuth2 token URLs are resolved
         * against it. Trailing slashes are removed.
         *
         * @param url the absolute URL, such as {@code https://api.example.com/v1}, or {@code null} to use the
         *     document's base URLs
         * @return this builder
         * @throws IllegalArgumentException if {@code url} is not a valid absolute URI
         */
        public Builder baseUrl(@Nullable String url) {
            if (url == null) {
                this.baseUrl = null;
                return this;
            }
            URI uri = URI.create(url);
            if (!uri.isAbsolute() || uri.isOpaque()) {
                throw new IllegalArgumentException("The base URL must be absolute: " + url);
            }
            int end = url.length();
            while (end > 0 && url.charAt(end - 1) == '/') {
                end--;
            }
            this.baseUrl = url.substring(0, end);
            return this;
        }

        /**
         * Sets the {@code name} of the generated call templates. By default it is the document's {@code info.title}
         * with non-word characters replaced by {@code _}, or a random name when there is no title.
         *
         * @param name the name, or {@code null} for the default
         * @return this builder
         */
        public Builder callTemplateName(@Nullable String name) {
            this.callTemplateName = name;
            return this;
        }

        /**
         * Sets the authentication used for operations that require authentication, in place of generated variable
         * references. It is applied only when it matches the operation's security scheme: the same authentication type
         * and, for API keys, the same location and name.
         *
         * @param auth the authentication, or {@code null} to always generate variable references
         * @return this builder
         */
        public Builder authTools(@Nullable Auth auth) {
            this.authTools = auth;
            return this;
        }

        /**
         * Creates a converter with the options set so far.
         *
         * @return the converter
         */
        public OpenApiConverter build() {
            return new OpenApiConverter(this);
        }
    }
}
