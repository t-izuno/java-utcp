package io.nncdevel.utcp.registry;

import io.nncdevel.utcp.annotation.SharedMutableState;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.variable.VariableLoader;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.spi.DefaultHttpClientFactory;
import io.nncdevel.utcp.spi.HttpClientFactory;
import io.nncdevel.utcp.spi.ToolPostProcessor;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Maps type names, such as the value of {@code call_template_type}, to their implementations, and converts the UTCP
 * data model to and from JSON objects.
 *
 * <p>
 * Registering a type name twice fails unless replacement is requested explicitly, so that two plugins cannot silently
 * shadow each other. Instances are safe for concurrent use.
 */
public final class UtcpRegistry {

    @SharedMutableState(reason = "Lazily created process-wide default registry; volatile with double-checked locking so that"
            + " it is created once.")
    private static volatile @Nullable UtcpRegistry defaultRegistry;

    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, TypedSerializer<? extends Auth>> auths = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, TypedSerializer<? extends VariableLoader>> variableLoaders = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, TypedSerializer<? extends CallTemplate>> callTemplates = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, CommunicationProtocol> protocols = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, Supplier<? extends CommunicationProtocol>> protocolFactories = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, ComponentFactory<? extends ConcurrentToolRepository>> repositories = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, ComponentFactory<? extends ToolSearchStrategy>> searchStrategies = new ConcurrentHashMap<>();
    @SharedMutableState(reason = "Type registrations made by plugins; a concurrent map because registration and lookup may "
            + "run on different threads. Entries are type names to stateless serializers or factories, "
            + "never per-user data.")
    private final Map<String, ComponentFactory<? extends ToolPostProcessor>> postProcessors = new ConcurrentHashMap<>();

    private final JsonCodec jsonCodec;
    private final HttpClientFactory httpClientFactory;

    private UtcpRegistry(JsonCodec jsonCodec, HttpClientFactory httpClientFactory) {
        this.jsonCodec = jsonCodec;
        this.httpClientFactory = httpClientFactory;
    }

    /**
     * Returns a builder that sets the collaborators handed to plugins and the plugins to install.
     *
     * @return a new builder with the default {@link JacksonJsonCodec} and {@link DefaultHttpClientFactory}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns an empty registry with the default collaborators.
     *
     * @return a new registry without registrations
     */
    public static UtcpRegistry empty() {
        return builder().build();
    }

    /**
     * Returns a new registry with the default collaborators and the given plugins installed in order.
     *
     * @param plugins the plugins
     * @return the registry
     */
    public static UtcpRegistry of(UtcpPlugin... plugins) {
        Builder builder = builder();
        for (UtcpPlugin plugin : plugins) {
            builder.plugin(plugin);
        }
        return builder.build();
    }

    /**
     * Returns a new registry with the default collaborators and every plugin found by {@link ServiceLoader} through a
     * class loader.
     *
     * @param classLoader the class loader to search
     * @return the registry
     */
    public static UtcpRegistry fromServiceLoader(ClassLoader classLoader) {
        return builder().plugins(classLoader).build();
    }

    /**
     * Returns the shared registry with the default collaborators and every plugin on the class path. It is created on
     * first use.
     *
     * @return the default registry
     */
    public static UtcpRegistry defaultRegistry() {
        UtcpRegistry result = defaultRegistry;
        if (result != null) {
            return result;
        }
        synchronized (UtcpRegistry.class) {
            result = defaultRegistry;
            if (result == null) {
                result = fromServiceLoader(Objects.requireNonNullElse(Thread.currentThread().getContextClassLoader(),
                        UtcpRegistry.class.getClassLoader()));
                defaultRegistry = result;
            }
            return result;
        }
    }

    /**
     * Returns the codec that plugins pass to their protocols and that clients use for configuration files.
     *
     * @return the JSON codec
     */
    public JsonCodec jsonCodec() {
        return jsonCodec;
    }

    /**
     * Returns the factory that HTTP-based protocols use to create their HTTP clients, so that proxy and timeout
     * settings apply to all of them.
     *
     * @return the HTTP client factory
     */
    public HttpClientFactory httpClientFactory() {
        return httpClientFactory;
    }

    /**
     * Installs a plugin.
     *
     * @param plugin the plugin
     * @return this registry
     */
    public UtcpRegistry install(UtcpPlugin plugin) {
        plugin.register(this);
        return this;
    }

    /**
     * Registers an authentication type.
     *
     * @param <T> the authentication class
     * @param type the value of {@code auth_type}
     * @param javaType the authentication class
     * @param serializer the serializer
     * @param replace whether an existing registration may be replaced
     */
    public <T extends Auth> void registerAuth(String type, Class<T> javaType, Serializer<T> serializer,
            boolean replace) {
        put(auths, "auth type", type, new TypedSerializer<>(javaType, serializer), replace);
    }

    /**
     * Registers a variable loader type.
     *
     * @param <T> the loader class
     * @param type the value of {@code variable_loader_type}
     * @param javaType the loader class
     * @param serializer the serializer
     * @param replace whether an existing registration may be replaced
     */
    public <T extends VariableLoader> void registerVariableLoader(String type, Class<T> javaType,
            Serializer<T> serializer, boolean replace) {
        put(variableLoaders, "variable loader type", type, new TypedSerializer<>(javaType, serializer), replace);
    }

    /**
     * Registers a call template type.
     *
     * @param <T> the call template class
     * @param type the value of {@code call_template_type}
     * @param javaType the call template class
     * @param serializer the serializer
     * @param replace whether an existing registration may be replaced
     */
    public <T extends CallTemplate> void registerCallTemplate(String type, Class<T> javaType,
            Serializer<T> serializer, boolean replace) {
        put(callTemplates, "call template type", type, new TypedSerializer<>(javaType, serializer), replace);
    }

    /**
     * Registers a communication protocol instance shared by every client. Use it for protocols without per-client
     * state.
     *
     * @param type the call template type the protocol handles
     * @param protocol the protocol
     * @param replace whether an existing registration may be replaced
     */
    public void registerCommunicationProtocol(String type, CommunicationProtocol protocol, boolean replace) {
        checkProtocolNotRegisteredAsOtherKind(type, protocolFactories, replace);
        put(protocols, "communication protocol", type, protocol, replace);
    }

    /**
     * Registers a communication protocol created for each client and closed with it. Use it for protocols that hold
     * connections or processes.
     *
     * @param type the call template type the protocol handles
     * @param factory creates a protocol instance
     * @param replace whether an existing registration may be replaced
     */
    public void registerCommunicationProtocolFactory(String type, Supplier<? extends CommunicationProtocol> factory,
            boolean replace) {
        checkProtocolNotRegisteredAsOtherKind(type, protocols, replace);
        put(protocolFactories, "communication protocol", type, factory, replace);
    }

    /**
     * Registers a tool repository type.
     *
     * @param type the value of {@code tool_repository_type}
     * @param factory creates a repository from its configuration
     * @param replace whether an existing registration may be replaced
     */
    public void registerToolRepository(String type, ComponentFactory<? extends ConcurrentToolRepository> factory,
            boolean replace) {
        put(repositories, "tool repository type", type, factory, replace);
    }

    /**
     * Registers a tool search strategy type.
     *
     * @param type the value of {@code tool_search_strategy_type}
     * @param factory creates a strategy from its configuration
     * @param replace whether an existing registration may be replaced
     */
    public void registerToolSearchStrategy(String type, ComponentFactory<? extends ToolSearchStrategy> factory,
            boolean replace) {
        put(searchStrategies, "tool search strategy type", type, factory, replace);
    }

    /**
     * Registers a tool post-processor type.
     *
     * @param type the value of {@code tool_post_processor_type}
     * @param factory creates a post-processor from its configuration
     * @param replace whether an existing registration may be replaced
     */
    public void registerToolPostProcessor(String type, ComponentFactory<? extends ToolPostProcessor> factory,
            boolean replace) {
        put(postProcessors, "tool post-processor type", type, factory, replace);
    }

    /**
     * Returns the shared protocol instance for a type.
     *
     * @param type the call template type
     * @return the protocol, or empty when the type is unknown or registered as a factory
     */
    public Optional<CommunicationProtocol> communicationProtocol(String type) {
        return Optional.ofNullable(protocols.get(type));
    }

    /**
     * Returns the protocol factory for a type.
     *
     * @param type the call template type
     * @return the factory, or empty when the type is unknown or registered as a shared instance
     */
    public Optional<Supplier<? extends CommunicationProtocol>> communicationProtocolFactory(String type) {
        return Optional.ofNullable(protocolFactories.get(type));
    }

    /**
     * Returns the types registered as protocol factories.
     *
     * @return the sorted type names
     */
    public Set<String> communicationProtocolFactoryTypes() {
        return new TreeSet<>(protocolFactories.keySet());
    }

    /**
     * Returns every registered protocol type.
     *
     * @return the sorted type names
     */
    public Set<String> communicationProtocolTypes() {
        Set<String> types = new TreeSet<>(protocols.keySet());
        types.addAll(protocolFactories.keySet());
        return types;
    }

    /**
     * Returns every registered call template type.
     *
     * @return the sorted type names
     */
    public Set<String> callTemplateTypes() {
        return new TreeSet<>(callTemplates.keySet());
    }

    /**
     * Returns the fields of a call template type whose values are not subject to variable substitution, as declared by
     * {@link Serializer#literalFieldPaths()}.
     *
     * @param callTemplateType the value of {@code call_template_type}
     * @return the paths, or an empty list when the type is not registered or declares none
     */
    public List<String> callTemplateLiteralFieldPaths(String callTemplateType) {
        TypedSerializer<? extends CallTemplate> serializer = callTemplates.get(callTemplateType);
        if (serializer == null) {
            return List.of();
        }
        return List.copyOf(serializer.serializer().literalFieldPaths());
    }

    /**
     * Creates a tool repository from its configuration.
     *
     * @param config the JSON object with {@code tool_repository_type}
     * @return the repository
     */
    public ConcurrentToolRepository createToolRepository(Map<String, ?> config) {
        return create(repositories, config, "tool_repository_type", "tool_repository");
    }

    /**
     * Creates a tool search strategy from its configuration.
     *
     * @param config the JSON object with {@code tool_search_strategy_type}
     * @return the strategy
     */
    public ToolSearchStrategy createToolSearchStrategy(Map<String, ?> config) {
        return create(searchStrategies, config, "tool_search_strategy_type", "tool_search_strategy");
    }

    /**
     * Creates a tool post-processor from its configuration.
     *
     * @param config the JSON object with {@code tool_post_processor_type}
     * @return the post-processor
     */
    public ToolPostProcessor createToolPostProcessor(Map<String, ?> config) {
        return create(postProcessors, config, "tool_post_processor_type", "post_processing");
    }

    /**
     * Converts a JSON object to an authentication object.
     *
     * @param map the JSON object with {@code auth_type}
     * @return the authentication
     */
    public Auth authFromMap(Map<String, ?> map) {
        return authFromMap(map, "");
    }

    /**
     * Converts a nested JSON object to an authentication object.
     *
     * @param map the JSON object with {@code auth_type}
     * @param path the location of the object, used in error messages
     * @return the authentication
     */
    Auth authFromMap(Map<String, ?> map, String path) {
        return fromMap(auths, map, "auth_type", path);
    }

    /**
     * Converts an authentication object to a JSON object.
     *
     * @param auth the authentication
     * @return the JSON object
     */
    public Map<String, Object> authToMap(Auth auth) {
        return toMap(auths, auth.authType(), auth, "auth_type");
    }

    /**
     * Converts a JSON object to a variable loader.
     *
     * @param map the JSON object with {@code variable_loader_type}
     * @return the loader
     */
    public VariableLoader variableLoaderFromMap(Map<String, ?> map) {
        return variableLoaderFromMap(map, "");
    }

    /**
     * Converts a nested JSON object to a variable loader.
     *
     * @param map the JSON object with {@code variable_loader_type}
     * @param path the location of the object, used in error messages
     * @return the loader
     */
    VariableLoader variableLoaderFromMap(Map<String, ?> map, String path) {
        return fromMap(variableLoaders, map, "variable_loader_type", path);
    }

    /**
     * Converts a variable loader to a JSON object.
     *
     * @param loader the loader
     * @return the JSON object
     */
    public Map<String, Object> variableLoaderToMap(VariableLoader loader) {
        return toMap(variableLoaders, loader.variableLoaderType(), loader, "variable_loader_type");
    }

    /**
     * Converts a JSON object to a call template.
     *
     * @param map the JSON object with {@code call_template_type}
     * @return the call template
     */
    public CallTemplate callTemplateFromMap(Map<String, ?> map) {
        return callTemplateFromMap(map, "");
    }

    /**
     * Converts a nested JSON object to a call template.
     *
     * @param map the JSON object with {@code call_template_type}
     * @param path the location of the object, used in error messages
     * @return the call template
     */
    CallTemplate callTemplateFromMap(Map<String, ?> map, String path) {
        return fromMap(callTemplates, map, "call_template_type", path);
    }

    /**
     * Converts a call template to a JSON object.
     *
     * @param callTemplate the call template
     * @return the JSON object
     */
    public Map<String, Object> callTemplateToMap(CallTemplate callTemplate) {
        return toMap(callTemplates, callTemplate.callTemplateType(), callTemplate, "call_template_type");
    }

    /**
     * Returns the fields every call template has ({@code name}, {@code call_template_type}, {@code auth},
     * {@code allowed_communication_protocols}) as a modifiable JSON object. Serializers of call templates start from
     * this map and add their own fields.
     *
     * @param callTemplate the call template
     * @return a new modifiable map
     */
    public Map<String, Object> callTemplateBaseMap(CallTemplate callTemplate) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", callTemplate.name());
        map.put("call_template_type", callTemplate.callTemplateType());
        Auth auth = callTemplate.auth();
        if (auth != null) {
            map.put("auth", authToMap(auth));
        }
        List<String> allowed = callTemplate.allowedCommunicationProtocols();
        if (allowed != null) {
            map.put("allowed_communication_protocols", allowed);
        }
        return map;
    }

    /**
     * Converts a JSON object to a tool.
     *
     * @param map the JSON object
     * @return the tool
     */
    public Tool toolFromMap(Map<String, ?> map) {
        return toolFromMap(MapReader.of(map, this));
    }

    /**
     * Converts a tool to a JSON object; {@code average_response_size} is omitted when unknown.
     *
     * @param tool the tool
     * @return a new modifiable JSON object
     */
    public Map<String, Object> toolToMap(Tool tool) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", tool.name());
        map.put("description", tool.description());
        map.put("inputs", tool.inputs().toMap());
        map.put("outputs", tool.outputs().toMap());
        map.put("tags", tool.tags());
        if (tool.averageResponseSize() != null) {
            map.put("average_response_size", tool.averageResponseSize());
        }
        map.put("tool_call_template", callTemplateToMap(tool.toolCallTemplate()));
        return map;
    }

    /**
     * Converts a JSON object to a manual. The versions default to the supported specification version and
     * {@value UtcpManual#DEFAULT_MANUAL_VERSION}.
     *
     * @param map the JSON object
     * @return the manual
     * @throws UtcpSerializerValidationException if {@code tools} is missing or a tool is invalid
     */
    public UtcpManual manualFromMap(Map<String, ?> map) {
        MapReader reader = MapReader.of(map, this);
        if (reader.optList("tools") == null) {
            throw reader.error("tools", "is required");
        }
        List<Tool> tools = new ArrayList<>();
        for (MapReader tool : reader.objectList("tools")) {
            tools.add(toolFromMap(tool));
        }
        return new UtcpManual(reader.optString("utcp_version", UtcpVersion.SPEC_VERSION),
                reader.optString("manual_version", UtcpManual.DEFAULT_MANUAL_VERSION), tools);
    }

    /**
     * Converts a JSON object that a server sent in answer to a discovery request to a manual. Tools without a
     * {@code tool_call_template} (absent or {@code null}) are called with {@code defaultToolCallTemplate}, as the
     * WebSocket, TCP, and UDP protocols let a server leave it out.
     *
     * @param map the JSON object
     * @param defaultToolCallTemplate the call template of tools that declare none, usually the manual call template
     * @return the manual
     * @throws UtcpSerializerValidationException if {@code tools} is missing or a tool is invalid
     */
    public UtcpManual manualFromMap(Map<String, ?> map, CallTemplate defaultToolCallTemplate) {
        if (!(map.get("tools") instanceof List<?> tools)) {
            return manualFromMap(map);
        }
        Map<String, Object> defaultTemplateMap = callTemplateToMap(defaultToolCallTemplate);
        List<@Nullable Object> completed = new ArrayList<>(tools.size());
        for (Object tool : tools) {
            completed.add(withToolCallTemplate(tool, defaultTemplateMap));
        }
        Map<String, @Nullable Object> copy = new LinkedHashMap<>(map);
        copy.put("tools", completed);
        return manualFromMap(copy);
    }

    /**
     * Converts a manual to a JSON object.
     *
     * @param manual the manual
     * @return a new modifiable JSON object
     */
    public Map<String, Object> manualToMap(UtcpManual manual) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("utcp_version", manual.utcpVersion());
        map.put("manual_version", manual.manualVersion());
        List<Object> tools = new ArrayList<>();
        manual.tools().forEach(t -> tools.add(toolToMap(t)));
        map.put("tools", tools);
        return map;
    }

    /**
     * Converts a JSON object to a client configuration. Absent fields keep the defaults of
     * {@link UtcpClientConfig#builder()}; repository, search strategy and post-processor objects are kept as maps.
     *
     * @param map the JSON object
     * @return the configuration
     * @throws UtcpSerializerValidationException if a field has the wrong type or a variable loader or manual call
     *     template is invalid
     */
    public UtcpClientConfig configFromMap(Map<String, ?> map) {
        MapReader reader = MapReader.of(map, this);
        UtcpClientConfig.Builder builder = UtcpClientConfig.builder();
        Map<String, String> variables = reader.optStringMap("variables");
        if (variables != null) {
            builder.variables(variables);
        }
        for (MapReader loader : reader.objectList("load_variables_from")) {
            builder.loadVariablesFrom(variableLoaderFromMap(loader.raw(), loader.path()));
        }
        Map<String, Object> repository = reader.optMap("tool_repository");
        if (repository != null) {
            builder.toolRepository(repository);
        }
        Map<String, Object> strategy = reader.optMap("tool_search_strategy");
        if (strategy != null) {
            builder.toolSearchStrategy(strategy);
        }
        for (MapReader processor : reader.objectList("post_processing")) {
            builder.postProcessor(new LinkedHashMap<>(processor.raw()));
        }
        for (MapReader template : reader.objectList("manual_call_templates")) {
            builder.manualCallTemplate(callTemplateFromMap(template.raw(), template.path()));
        }
        return builder.build();
    }

    /**
     * Converts a client configuration to a JSON object with every field present.
     *
     * @param config the configuration
     * @return a new modifiable JSON object
     */
    public Map<String, Object> configToMap(UtcpClientConfig config) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("variables", config.variables());
        List<Object> loaders = new ArrayList<>();
        for (VariableLoader loader : config.loadVariablesFrom()) {
            loaders.add(variableLoaderToMap(loader));
        }
        map.put("load_variables_from", loaders);
        map.put("tool_repository", config.toolRepository());
        map.put("tool_search_strategy", config.toolSearchStrategy());
        map.put("post_processing", config.postProcessing());
        List<Object> templates = new ArrayList<>();
        for (CallTemplate template : config.manualCallTemplates()) {
            templates.add(callTemplateToMap(template));
        }
        map.put("manual_call_templates", templates);
        return map;
    }

    /**
     * Converts a tool object; {@code description} defaults to the empty string, {@code tags} to an empty list and
     * {@code inputs}/{@code outputs} to the empty schema.
     */
    private static Tool toolFromMap(MapReader map) {
        return new Tool(map.requireString("name"), map.optString("description", ""), map.jsonSchema("inputs"),
                map.jsonSchema("outputs"), map.stringList("tags"), map.optInt("average_response_size"),
                map.requireCallTemplate("tool_call_template"));
    }

    private static @Nullable Object withToolCallTemplate(@Nullable Object tool, Map<String, Object> templateMap) {
        if (!(tool instanceof Map<?, ?> toolMap) || toolMap.get("tool_call_template") != null) {
            return tool;
        }
        Map<String, @Nullable Object> copy = new LinkedHashMap<>();
        toolMap.forEach((k, v) -> copy.put(String.valueOf(k), v));
        copy.put("tool_call_template", templateMap);
        return copy;
    }

    private static <V> void put(Map<String, V> target, String kind, String type, V value, boolean replace) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(value, "value");
        if (replace) {
            target.put(type, value);
        } else if (target.putIfAbsent(type, value) != null) {
            throw new IllegalStateException("The " + kind + " '" + type + "' is already registered; pass replace = true"
                    + " to replace it");
        }
    }

    private static void checkProtocolNotRegisteredAsOtherKind(String type, Map<String, ?> other, boolean replace) {
        if (other.containsKey(type)) {
            if (!replace) {
                throw new IllegalStateException("The communication protocol '" + type + "' is already registered;"
                        + " pass replace = true to replace it");
            }
            other.remove(type);
        }
    }

    private <T> T fromMap(Map<String, TypedSerializer<? extends T>> serializers, Map<String, ?> map, String typeKey,
            String path) {
        MapReader reader = MapReader.of(map, this, path);
        String type = reader.requireString(typeKey);
        TypedSerializer<? extends T> serializer = serializers.get(type);
        if (serializer == null) {
            throw reader.error(typeKey, "has the unknown value '" + type + "'; registered values: "
                    + new TreeSet<>(serializers.keySet()));
        }
        return serializer.serializer().fromMap(reader);
    }

    private <T> Map<String, Object> toMap(Map<String, TypedSerializer<? extends T>> serializers, String type,
            T value, String typeKey) {
        TypedSerializer<? extends T> serializer = serializers.get(type);
        if (serializer == null) {
            throw new UtcpSerializerValidationException("No serializer is registered for " + typeKey + " '" + type
                    + "'");
        }
        Set<String> explicitNullFields = serializer.serializer().explicitNullFields();
        Map<String, Object> map = new LinkedHashMap<>();
        map.put(typeKey, type);
        serializer.toMap(value, this).forEach((k, v) -> {
            if (v != null || explicitNullFields.contains(k)) {
                map.put(k, v);
            }
        });
        return map;
    }

    private <T> T create(Map<String, ComponentFactory<? extends T>> factories, Map<String, ?> config,
            String typeKey, String path) {
        MapReader reader = MapReader.of(config, this, path);
        String type = reader.requireString(typeKey);
        ComponentFactory<? extends T> factory = factories.get(type);
        if (factory == null) {
            throw reader.error(typeKey, "has the unknown value '" + type + "'; registered values: "
                    + new TreeSet<>(factories.keySet()));
        }
        return factory.create(reader);
    }

    /**
     * Builder of {@link UtcpRegistry}. Plugins are installed in the order they were added, after the collaborators are
     * set, so that each plugin can read {@link UtcpRegistry#jsonCodec()} and {@link UtcpRegistry#httpClientFactory()}
     * in {@link UtcpPlugin#register(UtcpRegistry)}. Not safe for concurrent use.
     */
    public static final class Builder {

        private JsonCodec jsonCodec = JacksonJsonCodec.create();
        private HttpClientFactory httpClientFactory = DefaultHttpClientFactory.create();
        private final List<UtcpPlugin> plugins = new ArrayList<>();

        private Builder() {
        }

        /**
         * Sets the JSON codec.
         *
         * @param codec the codec, for example one with tighter read limits; not null
         * @return this builder
         */
        public Builder jsonCodec(JsonCodec codec) {
            this.jsonCodec = Objects.requireNonNull(codec, "codec");
            return this;
        }

        /**
         * Sets the HTTP client factory.
         *
         * @param factory the factory, for example one with a proxy; not null
         * @return this builder
         */
        public Builder httpClientFactory(HttpClientFactory factory) {
            this.httpClientFactory = Objects.requireNonNull(factory, "factory");
            return this;
        }

        /**
         * Adds a plugin.
         *
         * @param plugin the plugin; not null
         * @return this builder
         */
        public Builder plugin(UtcpPlugin plugin) {
            plugins.add(Objects.requireNonNull(plugin, "plugin"));
            return this;
        }

        /**
         * Adds every plugin that {@link ServiceLoader} finds through a class loader.
         *
         * @param classLoader the class loader to search
         * @return this builder
         */
        public Builder plugins(ClassLoader classLoader) {
            ServiceLoader.load(UtcpPlugin.class, classLoader).forEach(plugins::add);
            return this;
        }

        /**
         * Builds the registry and installs the plugins.
         *
         * @return the registry
         * @throws IllegalStateException if two plugins register the same type name without replacement
         */
        public UtcpRegistry build() {
            UtcpRegistry registry = new UtcpRegistry(jsonCodec, httpClientFactory);
            plugins.forEach(registry::install);
            return registry;
        }
    }

    private record TypedSerializer<T>(Class<T> javaType, Serializer<T> serializer) {

        Map<String, Object> toMap(Object value, UtcpRegistry registry) {
            if (!javaType.isInstance(value)) {
                throw new UtcpSerializerValidationException(value.getClass().getName() + " cannot be serialized as "
                        + javaType.getName());
            }
            return serializer.toMap(javaType.cast(value), registry);
        }
    }
}
