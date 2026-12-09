package io.nncdevel.utcp.examples.cli;

import io.nncdevel.utcp.cli.CliCallTemplate;
import io.nncdevel.utcp.cli.CommandStep;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.JavaCommandLine;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.weather.WeatherLookup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Registers {@link OpenWeatherCommand} through the {@code cli} protocol and looks up the weather with its tools.
 *
 * <p>
 * The manual call template runs {@code OpenWeatherCommand manual}, whose output is the UTCP manual. Each tool runs the
 * command again with a subcommand; the tool arguments reach it as environment variables, and the API key and base URL
 * as the tool's {@code env_vars} {@code OPENWEATHER_API_KEY} and {@code OPENWEATHER_BASE_URL}, filled from the UTCP
 * variables {@code ${API_KEY}} and {@code ${BASE_URL}}. Neither appears in a command string. The commands are Bash, so
 * the sample needs a Unix-like system with {@code bash} on the {@code PATH}.
 *
 * <p>
 * Run it in the repository root or in the {@code utcp-examples} directory, with the place name as the optional first
 * argument (default {@code Tokyo}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.cli.CliSample -Dexec.args=London,GB
 * }</pre>
 *
 * <p>
 * The tools read the UTCP variables {@code openweather_API_KEY} (your OpenWeatherMap API key) and
 * {@code openweather_BASE_URL} ({@code https://api.openweathermap.org}) from {@code utcp-examples/.env} or from the
 * environment; see {@link SampleSetup}. Running it calls the real OpenWeatherMap API.
 */
public final class CliSample {

    /** The prefix of the tool names. */
    public static final String TOOL_PREFIX = SampleSetup.MANUAL_NAME + ".";

    private CliSample() {
        throw new AssertionError("No instances");
    }

    /**
     * Looks up the weather at a place and prints it.
     *
     * @param args the place name, optional
     */
    public static void main(String[] args) {
        String placeName = SampleSetup.placeName(args);
        try (UtcpClient client = connect(SampleSetup.rootDir(), Map.of())) {
            System.out.print(lookUp(client, placeName).format());
        }
    }

    /**
     * Returns the manual call template: it runs {@code OpenWeatherCommand manual} with the {@code java} executable and
     * class path of this JVM.
     *
     * @return the call template
     */
    public static CliCallTemplate manualCallTemplate() {
        return new CliCallTemplate(SampleSetup.MANUAL_NAME, List.of(CommandStep.of(OpenWeatherCommand.launchCommand()
                + " manual")), Map.of(OpenWeatherCommand.JAVA_ENV, JavaCommandLine.javaExecutable(),
                        OpenWeatherCommand.CLASS_PATH_ENV, JavaCommandLine.classPath()),
                null, null, null);
    }

    /**
     * Creates a client with the command's manual registered.
     *
     * @param rootDir the root directory that holds the {@code .env} file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @return the client; the caller closes it
     * @throws IllegalStateException if the manual cannot be registered
     */
    public static UtcpClient connect(Path rootDir, Map<String, String> variables) {
        return SampleSetup.createClient(rootDir, SampleSetup.config(variables, List.of()), manualCallTemplate());
    }

    /**
     * Looks up the weather at a place with the command's tools.
     *
     * @param client a client returned by {@link #connect}
     * @param placeName the place name, such as {@code London,GB}
     * @return the report
     * @throws IllegalArgumentException if no place matches the name
     * @throws IllegalStateException if a tool returns an error message instead of JSON, for example because the API key
     *     is invalid
     */
    public static WeatherReport lookUp(UtcpClient client, String placeName) {
        return new WeatherLookup(client, TOOL_PREFIX).byPlaceName(placeName);
    }
}
