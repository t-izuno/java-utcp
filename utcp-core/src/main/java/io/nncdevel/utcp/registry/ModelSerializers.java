package io.nncdevel.utcp.registry;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.data.variable.VariableLoader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Conversion of the non-polymorphic data model types. */
final class ModelSerializers {

    private ModelSerializers() {
    }

    /**
     * Converts a JSON object to a tool. {@code description} defaults to the empty string, {@code tags} to an empty list
     * and {@code inputs}/{@code outputs} to the empty schema.
     *
     * @param map the tool object
     * @return the tool
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if {@code name} or
     *     {@code tool_call_template} is missing or a field has the wrong type
     */
    static Tool toolFromMap(MapReader map) {
        return new Tool(map.requireString("name"), map.optString("description", ""), map.jsonSchema("inputs"),
                map.jsonSchema("outputs"), map.stringList("tags"), map.optInt("average_response_size"),
                map.requireCallTemplate("tool_call_template"));
    }

    /**
     * Converts a tool to a JSON object; {@code average_response_size} is omitted when unknown.
     *
     * @param tool the tool
     * @param registry converts the tool call template
     * @return a new modifiable map
     */
    static Map<String, Object> toolToMap(Tool tool, UtcpRegistry registry) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", tool.name());
        map.put("description", tool.description());
        map.put("inputs", tool.inputs().toMap());
        map.put("outputs", tool.outputs().toMap());
        map.put("tags", tool.tags());
        if (tool.averageResponseSize() != null) {
            map.put("average_response_size", tool.averageResponseSize());
        }
        map.put("tool_call_template", registry.callTemplateToMap(tool.toolCallTemplate()));
        return map;
    }

    /**
     * Converts a JSON object to a manual. The versions default to the supported specification version and
     * {@value UtcpManual#DEFAULT_MANUAL_VERSION}.
     *
     * @param map the manual object
     * @return the manual
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if {@code tools} is missing or a tool is
     *     invalid
     */
    static UtcpManual manualFromMap(MapReader map) {
        if (map.optList("tools") == null) {
            throw map.error("tools", "is required");
        }
        List<Tool> tools = new ArrayList<>();
        for (MapReader tool : map.objectList("tools")) {
            tools.add(toolFromMap(tool));
        }
        return new UtcpManual(map.optString("utcp_version", UtcpVersion.SPEC_VERSION),
                map.optString("manual_version", UtcpManual.DEFAULT_MANUAL_VERSION), tools);
    }

    /**
     * Converts a manual to a JSON object.
     *
     * @param manual the manual
     * @param registry converts the tool call templates
     * @return a new modifiable map
     */
    static Map<String, Object> manualToMap(UtcpManual manual, UtcpRegistry registry) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("utcp_version", manual.utcpVersion());
        map.put("manual_version", manual.manualVersion());
        List<Object> tools = new ArrayList<>();
        manual.tools().forEach(t -> tools.add(toolToMap(t, registry)));
        map.put("tools", tools);
        return map;
    }

    /**
     * Converts a JSON object to a client configuration. Absent fields keep the defaults of
     * {@link UtcpClientConfig#builder()}; repository, search strategy and post-processor objects are kept as maps.
     *
     * @param map the configuration object
     * @return the configuration
     * @throws io.nncdevel.utcp.exception.UtcpSerializerValidationException if a field has the wrong type or a variable
     *     loader or manual call template is invalid
     */
    static UtcpClientConfig configFromMap(MapReader map) {
        UtcpClientConfig.Builder builder = UtcpClientConfig.builder();
        Map<String, String> variables = map.optStringMap("variables");
        if (variables != null) {
            builder.variables(variables);
        }
        for (MapReader loader : map.objectList("load_variables_from")) {
            builder.loadVariablesFrom(map.registry().variableLoaderFromMap(loader.raw(), loader.path()));
        }
        Map<String, Object> repository = map.optMap("tool_repository");
        if (repository != null) {
            builder.toolRepository(repository);
        }
        Map<String, Object> strategy = map.optMap("tool_search_strategy");
        if (strategy != null) {
            builder.toolSearchStrategy(strategy);
        }
        for (MapReader processor : map.objectList("post_processing")) {
            builder.postProcessor(new LinkedHashMap<>(processor.raw()));
        }
        for (MapReader template : map.objectList("manual_call_templates")) {
            builder.manualCallTemplate(map.registry().callTemplateFromMap(template.raw(), template.path()));
        }
        return builder.build();
    }

    /**
     * Converts a client configuration to a JSON object with every field present.
     *
     * @param config the configuration
     * @param registry converts the variable loaders and manual call templates
     * @return a new modifiable map
     */
    static Map<String, Object> configToMap(UtcpClientConfig config, UtcpRegistry registry) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("variables", config.variables());
        List<Object> loaders = new ArrayList<>();
        for (VariableLoader loader : config.loadVariablesFrom()) {
            loaders.add(registry.variableLoaderToMap(loader));
        }
        map.put("load_variables_from", loaders);
        map.put("tool_repository", config.toolRepository());
        map.put("tool_search_strategy", config.toolSearchStrategy());
        map.put("post_processing", config.postProcessing());
        List<Object> templates = new ArrayList<>();
        for (CallTemplate template : config.manualCallTemplates()) {
            templates.add(registry.callTemplateToMap(template));
        }
        map.put("manual_call_templates", templates);
        return map;
    }
}
