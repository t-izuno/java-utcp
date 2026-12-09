package io.nncdevel.utcp.examples.mcp;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.JavaCommandLine;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.examples.weather.WeatherLookup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.mcp.McpCallTemplate;
import io.nncdevel.utcp.mcp.McpServerConfig;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Starts {@link OpenWeatherMcpServer} as a stdio MCP server through the {@code mcp} protocol and looks up the weather
 * with its tools.
 *
 * <p>
 * The manual call template declares one server, {@value #SERVER_NAME}, started with the {@code java} executable and
 * class path of this JVM. The API key and base URL reach the server through the {@code env} of the server entry as
 * {@code OPENWEATHER_API_KEY} and {@code OPENWEATHER_BASE_URL}, filled from the UTCP variables {@code ${API_KEY}} and
 * {@code ${BASE_URL}}; they never appear in the arguments. The tools are named {@code openweather.weather.<tool>}:
 * manual, server, tool.
 *
 * <p>
 * Run it in the repository root or in the {@code utcp-examples} directory, with the place name as the optional first
 * argument (default {@code Tokyo}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.mcp.McpSample -Dexec.args=London,GB
 * }</pre>
 *
 * <p>
 * The server reads the UTCP variables {@code openweather_API_KEY} (your OpenWeatherMap API key) and
 * {@code openweather_BASE_URL} ({@code https://api.openweathermap.org}) from {@code utcp-examples/.env} or from the
 * environment; see {@link SampleSetup}. Running it calls the real OpenWeatherMap API.
 */
public final class McpSample {

    /** The name of the MCP server in the manual call template. */
    public static final String SERVER_NAME = "weather";

    /** The prefix of the tool names. */
    public static final String TOOL_PREFIX = SampleSetup.MANUAL_NAME + "." + SERVER_NAME + ".";

    private McpSample() {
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
     * Returns the manual call template: one stdio server that runs {@link OpenWeatherMcpServer}.
     *
     * @return the call template
     */
    public static McpCallTemplate manualCallTemplate() {
        McpServerConfig server = new McpServerConfig.Stdio(JavaCommandLine.javaExecutable(), List.of("-cp",
                JavaCommandLine.classPath(), OpenWeatherMcpServer.class.getName()), null,
                Map.of(
                        OpenWeatherClient.API_KEY_ENV, "${API_KEY}", OpenWeatherClient.BASE_URL_ENV, "${BASE_URL}"));
        return new McpCallTemplate(SampleSetup.MANUAL_NAME, Map.of(SERVER_NAME, server), null, false, null);
    }

    /**
     * Creates a client with the server's tools registered; the server process runs until the client is closed.
     *
     * @param rootDir the root directory that holds the {@code .env} file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @return the client; the caller closes it, which stops the server
     * @throws IllegalStateException if the server cannot be started or its tools cannot be listed
     */
    public static UtcpClient connect(Path rootDir, Map<String, String> variables) {
        return SampleSetup.createClient(rootDir, SampleSetup.config(variables, List.of()), manualCallTemplate());
    }

    /**
     * Looks up the weather at a place with the server's tools.
     *
     * @param client a client returned by {@link #connect}
     * @param placeName the place name, such as {@code London,GB}
     * @return the report
     * @throws IllegalArgumentException if no place matches the name
     * @throws io.nncdevel.utcp.exception.UtcpException if a tool fails, for example because the API key is invalid
     */
    public static WeatherReport lookUp(UtcpClient client, String placeName) {
        return new WeatherLookup(client, TOOL_PREFIX).byPlaceName(placeName);
    }
}
