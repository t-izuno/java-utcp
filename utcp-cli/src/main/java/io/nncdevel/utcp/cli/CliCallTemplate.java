package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.auth.Auth;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Call template of the {@code cli} protocol: command steps run in order by one shell process, so that directory changes
 * and shell variables persist from one step to the next.
 *
 * <p>
 * The environment of the process is composed as follows: host variables named by {@code inheritEnvVars} (or, when it is
 * {@code null}, a built-in list of variables that shells need, such as {@code PATH}, {@code HOME} and {@code LANG}),
 * then {@code envVars}, which override inherited values. An empty {@code inheritEnvVars} inherits nothing.
 * Authentication does not apply to this protocol, so {@link #auth()} is always {@code null}.
 *
 * @param name the name of the call template; for a manual call template, the manual name
 * @param commands the command steps; not empty
 * @param envVars variables set for every step, or {@code null}; values may be UTCP variable references, which the
 *     client substitutes before the call
 * @param inheritEnvVars names of host variables passed to the process, or {@code null} for the built-in list
 * @param workingDir the working directory of the process, or {@code null} for the working directory of this JVM; a
 *     relative path is resolved against the working directory of this JVM
 * @param allowedCommunicationProtocols the protocol types that tools of this manual may use, or {@code null}
 */
public record CliCallTemplate(String name, List<CommandStep> commands, @Nullable Map<String, String> envVars,
        @Nullable List<String> inheritEnvVars, @Nullable String workingDir,
        @Nullable List<String> allowedCommunicationProtocols) implements CallTemplate {

    /** The value of {@code call_template_type}. */
    public static final String TYPE = "cli";

    /**
     * Validates and copies the components.
     *
     * @throws IllegalArgumentException if {@code commands} is empty
     */
    public CliCallTemplate {
        Objects.requireNonNull(name, "name");
        commands = List.copyOf(commands);
        if (commands.isEmpty()) {
            throw new IllegalArgumentException("commands must not be empty");
        }
        if (envVars != null) {
            envVars = Map.copyOf(envVars);
        }
        if (inheritEnvVars != null) {
            inheritEnvVars = List.copyOf(inheritEnvVars);
        }
        if (allowedCommunicationProtocols != null) {
            allowedCommunicationProtocols = List.copyOf(allowedCommunicationProtocols);
        }
    }

    /**
     * Creates a call template with the default environment and working directory.
     *
     * @param name the name
     * @param commands the command steps; not empty
     * @return the call template
     */
    public static CliCallTemplate of(String name, List<CommandStep> commands) {
        return new CliCallTemplate(name, commands, null, null, null, null);
    }

    @Override
    public String callTemplateType() {
        return TYPE;
    }

    @Override
    public @Nullable Auth auth() {
        return null;
    }

    @Override
    public String toString() {
        // envVars may hold secrets after substitution, so only their names are shown.
        Object envVarNames = Optional.ofNullable(envVars).map(Map::keySet).orElse(null);
        return "CliCallTemplate[name=" + name + ", commands=" + commands + ", envVars="
                + envVarNames + ", inheritEnvVars=" + inheritEnvVars
                + ", workingDir=" + workingDir + ", allowedCommunicationProtocols=" + allowedCommunicationProtocols
                + "]";
    }
}
