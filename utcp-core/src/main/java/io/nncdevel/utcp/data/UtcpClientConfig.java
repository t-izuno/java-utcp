package io.nncdevel.utcp.data;

import io.nncdevel.utcp.data.variable.VariableLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Configuration of a UTCP client.
 *
 * <p>
 * The tool repository, the search strategy, and the post-processors are kept as their JSON object representation (for
 * example {@code {"tool_post_processor_type": "limit_strings", "limit": 100}}) because their types are provided by
 * plugins; the client resolves them through the registry when it is created.
 *
 * @param variables variables defined directly in the config
 * @param loadVariablesFrom variable loaders consulted in order after {@code variables}
 * @param toolRepository the tool repository configuration
 * @param toolSearchStrategy the search strategy configuration
 * @param postProcessing post-processor configurations applied in order to every tool result
 * @param manualCallTemplates manuals registered when the client is created
 */
public record UtcpClientConfig(Map<String, String> variables, List<VariableLoader> loadVariablesFrom,
        Map<String, Object> toolRepository, Map<String, Object> toolSearchStrategy,
        List<Map<String, Object>> postProcessing, List<CallTemplate> manualCallTemplates) {

    /** The default tool repository configuration. */
    public static final Map<String, Object> DEFAULT_TOOL_REPOSITORY = Map.of("tool_repository_type", "in_memory");

    /** The default search strategy configuration. */
    public static final Map<String, Object> DEFAULT_TOOL_SEARCH_STRATEGY = Map.of("tool_search_strategy_type",
            "tag_and_description_word_match");

    /** Validates and copies the components. */
    public UtcpClientConfig {
        variables = Map.copyOf(variables);
        loadVariablesFrom = List.copyOf(loadVariablesFrom);
        toolRepository = UnmodifiableDeepCopies.deepCopyMap(toolRepository);
        toolSearchStrategy = UnmodifiableDeepCopies.deepCopyMap(toolSearchStrategy);
        List<Map<String, Object>> processors = new ArrayList<>();
        postProcessing.forEach(p -> processors.add(UnmodifiableDeepCopies.deepCopyMap(p)));
        postProcessing = List.copyOf(processors);
        manualCallTemplates = List.copyOf(manualCallTemplates);
    }

    /**
     * Returns a config with every default.
     *
     * @return the default config
     */
    public static UtcpClientConfig defaults() {
        return builder().build();
    }

    /**
     * Returns a builder initialized with the defaults.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns a copy with other variables.
     *
     * @param newVariables the variables
     * @return the copied config
     */
    public UtcpClientConfig withVariables(Map<String, String> newVariables) {
        return new UtcpClientConfig(newVariables, loadVariablesFrom, toolRepository, toolSearchStrategy,
                postProcessing, manualCallTemplates);
    }

    /** Builder of {@link UtcpClientConfig}. */
    public static final class Builder {

        private final Map<String, String> variables = new LinkedHashMap<>();
        private final List<VariableLoader> loaders = new ArrayList<>();
        private Map<String, Object> toolRepository = DEFAULT_TOOL_REPOSITORY;
        private Map<String, Object> toolSearchStrategy = DEFAULT_TOOL_SEARCH_STRATEGY;
        private final List<Map<String, Object>> postProcessing = new ArrayList<>();
        private final List<CallTemplate> manualCallTemplates = new ArrayList<>();

        private Builder() {
        }

        /**
         * Adds a variable.
         *
         * @param name the fully qualified (namespaced) name
         * @param value the value
         * @return this builder
         */
        public Builder variable(String name, String value) {
            variables.put(Objects.requireNonNull(name), Objects.requireNonNull(value));
            return this;
        }

        /**
         * Adds variables.
         *
         * @param values the variables
         * @return this builder
         */
        public Builder variables(Map<String, String> values) {
            values.forEach(this::variable);
            return this;
        }

        /**
         * Adds a variable loader.
         *
         * @param loader the loader
         * @return this builder
         */
        public Builder loadVariablesFrom(VariableLoader loader) {
            loaders.add(Objects.requireNonNull(loader));
            return this;
        }

        /**
         * Sets the tool repository configuration.
         *
         * @param config the JSON object representation
         * @return this builder
         */
        public Builder toolRepository(Map<String, Object> config) {
            this.toolRepository = Objects.requireNonNull(config);
            return this;
        }

        /**
         * Sets the search strategy configuration.
         *
         * @param config the JSON object representation
         * @return this builder
         */
        public Builder toolSearchStrategy(Map<String, Object> config) {
            this.toolSearchStrategy = Objects.requireNonNull(config);
            return this;
        }

        /**
         * Adds a post-processor configuration.
         *
         * @param config the JSON object representation
         * @return this builder
         */
        public Builder postProcessor(Map<String, Object> config) {
            postProcessing.add(Objects.requireNonNull(config));
            return this;
        }

        /**
         * Adds a manual registered when the client is created.
         *
         * @param callTemplate the manual call template
         * @return this builder
         */
        public Builder manualCallTemplate(CallTemplate callTemplate) {
            manualCallTemplates.add(Objects.requireNonNull(callTemplate));
            return this;
        }

        /**
         * Builds the config.
         *
         * @return the config
         */
        public UtcpClientConfig build() {
            return new UtcpClientConfig(variables, loaders, toolRepository, toolSearchStrategy, postProcessing,
                    manualCallTemplates);
        }
    }
}
