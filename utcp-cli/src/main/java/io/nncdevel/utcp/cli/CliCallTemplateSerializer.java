package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts {@link CliCallTemplate}. {@code inherit_env_vars} keeps the difference between absent ({@code null}) and
 * empty, because the two select different environments. The commands are literal fields: the client does not substitute
 * UTCP variables in them.
 */
final class CliCallTemplateSerializer implements Serializer<CliCallTemplate> {

    /** Creates the serializer; it is stateless. */
    CliCallTemplateSerializer() {
        // Nothing to initialize.
    }

    @Override
    public CliCallTemplate fromMap(MapReader map) {
        if (map.opt("auth") != null) {
            throw map.error("auth", "is not supported by the cli protocol");
        }
        List<MapReader> stepReaders = map.objectList("commands");
        if (stepReaders.isEmpty()) {
            throw map.error("commands", "must contain at least one command");
        }
        List<CommandStep> steps = new ArrayList<>(stepReaders.size());
        for (MapReader step : stepReaders) {
            String command = step.requireString("command");
            if (command.isBlank()) {
                throw step.error("command", "must not be blank");
            }
            Object append = step.opt("append_to_final_output");
            if (append != null && !(append instanceof Boolean)) {
                throw step.error("append_to_final_output", "must be a boolean");
            }
            steps.add(new CommandStep(command, (Boolean) append));
        }
        return new CliCallTemplate(map.callTemplateName(), steps, map.optStringMap("env_vars"),
                map.optStringList("inherit_env_vars"), map.optString("working_dir"),
                map.allowedCommunicationProtocols());
    }

    /**
     * Returns {@code commands[].command}. Commands use {@code $} for shell variables and for
     * {@code CMD_<index>_OUTPUT}, and substituting variable values into a script would let those values become shell
     * syntax; configuration and secrets reach commands through {@code env_vars}, which the client still substitutes.
     */
    @Override
    public List<String> literalFieldPaths() {
        return List.of("commands[].command");
    }

    @Override
    public Map<String, Object> toMap(CliCallTemplate value, UtcpRegistry registry) {
        Map<String, Object> map = registry.callTemplateBaseMap(value);
        List<Map<String, Object>> steps = new ArrayList<>(value.commands().size());
        for (CommandStep step : value.commands()) {
            Map<String, Object> stepMap = new LinkedHashMap<>();
            stepMap.put("command", step.command());
            if (step.appendToFinalOutput() != null) {
                stepMap.put("append_to_final_output", step.appendToFinalOutput());
            }
            steps.add(stepMap);
        }
        map.put("commands", steps);
        map.put("env_vars", value.envVars());
        map.put("inherit_env_vars", value.inheritEnvVars());
        map.put("working_dir", value.workingDir());
        return map;
    }
}
