package io.nncdevel.utcp.examples.cli;

import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.owm.OpenWeatherApiException;
import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A command-line program that calls OpenWeatherMap and writes the JSON response to standard output; the tool behind the
 * cli sample.
 *
 * <p>
 * Usage: {@code OpenWeatherCommand <subcommand> <arguments...>}
 * <ul>
 * <li>{@code manual}: writes the UTCP manual that describes the subcommands below as {@code cli} tools.</li>
 * <li><code>direct_geocoding &lt;q&gt; &lt;limit&gt;</code></li>
 * <li>{@code reverse_geocoding <lat> <lon> <limit>}</li>
 * <li>{@code current_weather <lat> <lon> <units>}</li>
 * <li>{@code forecast <lat> <lon> <units> <cnt>}</li>
 * </ul>
 * The API key and the base URL are read from the environment variables {@value OpenWeatherClient#API_KEY_ENV} and
 * {@value OpenWeatherClient#BASE_URL_ENV}, never from the arguments, so they do not appear in the process list. The
 * exit status is 0 on success, 1 when OpenWeatherMap answers with an error, cannot be reached, or redirects outside the
 * trust boundary, and 2 for a usage error, a missing setting, or a base URL outside the trust boundary; errors are
 * written to standard error, which the {@code cli} protocol returns as the tool result.
 *
 * <p>
 * The command is a Java program rather than a shell script around {@code curl}, so it needs nothing beyond the JDK that
 * runs the samples, and it keeps the API key out of the arguments of any process. It runs with the {@code java}
 * executable and class path given by {@value #JAVA_ENV} and {@value #CLASS_PATH_ENV}; the manual passes both to every
 * tool, so the tools run on the same JDK and libraries as the client.
 */
public final class OpenWeatherCommand {

    /** The environment variable of the tool processes that holds the {@code java} executable. */
    public static final String JAVA_ENV = "OPENWEATHER_JAVA";

    /** The environment variable of the tool processes that holds the class path of this command. */
    public static final String CLASS_PATH_ENV = "OPENWEATHER_CLASSPATH";

    /** The exit status of a successful run. */
    public static final int EXIT_OK = 0;

    /** The exit status when OpenWeatherMap answers with an error or cannot be reached. */
    public static final int EXIT_API_ERROR = 1;

    /** The exit status of a usage error. */
    public static final int EXIT_USAGE = 2;

    private static final String MANUAL = "manual";
    private static final Map<String, List<String>> PARAMETERS = parameters();

    private OpenWeatherCommand() {
        throw new AssertionError("No instances");
    }

    /**
     * Runs the command with the environment of this process and exits with its status.
     *
     * @param args the subcommand and its arguments
     */
    public static void main(String[] args) {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);
        int status = run(List.of(args), System.getenv(), out, err);
        out.flush();
        err.flush();
        if (status != EXIT_OK) {
            System.exit(status);
        }
    }

    /**
     * Runs the command.
     *
     * @param args the subcommand and its arguments
     * @param environment the environment variables; {@value OpenWeatherClient#API_KEY_ENV} and
     *     {@value OpenWeatherClient#BASE_URL_ENV} are needed by every subcommand except {@code manual}
     * @param out receives the JSON result
     * @param err receives error messages
     * @return the exit status: {@link #EXIT_OK}, {@link #EXIT_API_ERROR} or {@link #EXIT_USAGE}
     */
    public static int run(List<String> args, Map<String, String> environment, PrintStream out, PrintStream err) {
        if (args.size() == 1 && MANUAL.equals(args.get(0))) {
            try {
                out.println(JacksonJsonCodec.create().writeJson(manual(environment)));
                return EXIT_OK;
            } catch (IllegalArgumentException e) {
                err.println(e.getMessage());
                return EXIT_USAGE;
            }
        }
        if (args.isEmpty()) {
            err.println(usage());
            return EXIT_USAGE;
        }
        List<String> parameters = PARAMETERS.get(args.get(0));
        if (parameters == null || args.size() != parameters.size() + 1) {
            err.println(usage());
            return EXIT_USAGE;
        }
        OpenWeatherClient client;
        try {
            client = OpenWeatherClient.fromEnvironment(environment);
        } catch (IllegalArgumentException | UtcpSecurityException e) {
            // A missing variable or a base URL outside the trust boundary is a mistake in the settings.
            err.println(e.getMessage());
            return EXIT_USAGE;
        }
        return call(client, args.get(0), args.subList(1, args.size()), out, err);
    }

    private static int call(OpenWeatherClient client, String subcommand, List<String> values, PrintStream out,
            PrintStream err) {
        try {
            out.println(switch (subcommand) {
                case "direct_geocoding" -> client.directGeocoding(values.get(0), values.get(1));
                case "reverse_geocoding" -> client.reverseGeocoding(values.get(0), values.get(1), values.get(2));
                case "current_weather" -> client.currentWeather(values.get(0), values.get(1), values.get(2));
                default -> client.forecast(values.get(0), values.get(1), values.get(2), values.get(3));
            });
            return EXIT_OK;
        } catch (OpenWeatherApiException | UncheckedIOException | UtcpSecurityException e) {
            // UtcpSecurityException here is a redirect the trust boundary refused: the server's doing, not a usage error.
            err.println(e.getMessage());
            return EXIT_API_ERROR;
        }
    }

    /**
     * Returns the shell command that starts this program, reading the {@code java} executable and the class path from
     * {@value #JAVA_ENV} and {@value #CLASS_PATH_ENV}.
     *
     * @return the command in Bash syntax, without a subcommand
     */
    public static String launchCommand() {
        return "\"$" + JAVA_ENV + "\" -cp \"$" + CLASS_PATH_ENV + "\" " + OpenWeatherCommand.class.getName();
    }

    /**
     * Returns the UTCP manual of the command: one {@code cli} tool per subcommand. Each tool passes the tool arguments
     * through {@code UTCP_ARG_<name>_UTCP_END} placeholders, which the {@code cli} protocol turns into environment
     * variable references, and gets the API key and base URL as the UTCP variables {@code ${API_KEY}} and
     * {@code ${BASE_URL}}, which the client resolves in the namespace of the manual.
     *
     * @param environment the environment of the discovery run; {@value #JAVA_ENV} and {@value #CLASS_PATH_ENV} are
     *     copied into the tools
     * @return the manual as a JSON object
     * @throws IllegalArgumentException if {@value #JAVA_ENV} or {@value #CLASS_PATH_ENV} is not set
     */
    public static Map<String, Object> manual(Map<String, String> environment) {
        Map<String, String> toolEnvironment = new LinkedHashMap<>();
        toolEnvironment.put(JAVA_ENV, require(environment, JAVA_ENV));
        toolEnvironment.put(CLASS_PATH_ENV, require(environment, CLASS_PATH_ENV));
        toolEnvironment.put(OpenWeatherClient.API_KEY_ENV, "${API_KEY}");
        toolEnvironment.put(OpenWeatherClient.BASE_URL_ENV, "${BASE_URL}");
        List<Object> tools = List.of(
                tool("direct_geocoding", "Finds the coordinates of a place by its name", List.of("geocoding"),
                        Map.of("q", stringProperty("City name, optionally with state and country code, such as"
                                + " London,GB"), "limit", integerProperty("Maximum number of places, 1 to 5")),
                        toolEnvironment),
                tool("reverse_geocoding", "Finds the names of places near coordinates", List.of("geocoding"),
                        Map.of("lat", numberProperty("Latitude"), "lon", numberProperty("Longitude"), "limit",
                                integerProperty("Maximum number of places")),
                        toolEnvironment),
                tool("current_weather", "Gets the current weather at coordinates", List.of("weather"),
                        Map.of("lat", numberProperty("Latitude"), "lon", numberProperty("Longitude"), "units",
                                unitsProperty()),
                        toolEnvironment),
                tool("forecast", "Gets the 5 day forecast in 3 hour steps at coordinates", List.of("weather"),
                        Map.of("lat", numberProperty("Latitude"), "lon", numberProperty("Longitude"), "units",
                                unitsProperty(), "cnt", integerProperty("Number of 3 hour steps")),
                        toolEnvironment));
        return Map.of("utcp_version", UtcpVersion.SPEC_VERSION, "manual_version", "1.0.0", "tools", tools);
    }

    private static Map<String, Object> tool(String name, String description, List<String> tags,
            Map<String, Object> properties, Map<String, String> toolEnvironment) {
        List<String> parameters = Objects.requireNonNull(PARAMETERS.get(name), name);
        StringBuilder command = new StringBuilder(launchCommand()).append(' ').append(name);
        parameters.forEach(parameter -> command.append(" UTCP_ARG_").append(parameter).append("_UTCP_END"));
        Map<String, Object> callTemplate = new LinkedHashMap<>();
        callTemplate.put("call_template_type", "cli");
        callTemplate.put("name", SampleSetup.MANUAL_NAME);
        callTemplate.put("commands", List.of(Map.of("command", command.toString())));
        callTemplate.put("env_vars", toolEnvironment);
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", description + " (OpenWeatherMap, through a command)");
        tool.put("tags", tags);
        // Every placeholder must have an argument, so every input is required.
        tool.put("inputs", Map.of("type", "object", "properties", properties, "required", parameters));
        tool.put("tool_call_template", callTemplate);
        return tool;
    }

    private static Map<String, Object> stringProperty(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> numberProperty(String description) {
        return Map.of("type", "number", "description", description);
    }

    private static Map<String, Object> integerProperty(String description) {
        return Map.of("type", "integer", "description", description);
    }

    private static Map<String, Object> unitsProperty() {
        return Map.of("type", "string", "description", "Units of measurement", "enum", List.of("standard", "metric",
                "imperial"));
    }

    private static Map<String, List<String>> parameters() {
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        parameters.put("direct_geocoding", List.of("q", "limit"));
        parameters.put("reverse_geocoding", List.of("lat", "lon", "limit"));
        parameters.put("current_weather", List.of("lat", "lon", "units"));
        parameters.put("forecast", List.of("lat", "lon", "units", "cnt"));
        return Collections.unmodifiableMap(parameters);
    }

    private static String usage() {
        StringBuilder usage = new StringBuilder("Usage: OpenWeatherCommand manual");
        PARAMETERS.forEach((name, parameters) -> usage.append(System.lineSeparator()).append(
                "       OpenWeatherCommand ").append(name).append(" <").append(String.join("> <", parameters)).append(
                        '>'));
        return usage.toString();
    }

    private static String require(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("The environment variable " + name + " is not set");
        }
        return value;
    }
}
