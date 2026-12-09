package io.nncdevel.utcp.examples.openapi;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.weather.WeatherLookup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.file.FileCallTemplate;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Converts the OpenWeatherMap OpenAPI description ({@code openweather/openweather-openapi.yaml}) into UTCP tools
 * through the {@code file} protocol and looks up the weather with them.
 *
 * <p>
 * OpenWeatherMap publishes no OpenAPI document, so the module ships one written from the API documentation. The
 * {@code file} protocol recognizes it by its {@code openapi} field and converts each operation into an {@code http}
 * tool named after its {@code operationId}. The {@code apiKey} security scheme becomes {@code api_key} authentication
 * in the {@code appid} query parameter with the value {@code ${API_KEY}}, and the tools call the server URL of the
 * document, {@code https://api.openweathermap.org}.
 *
 * <p>
 * Run it in the repository root or in the {@code utcp-examples} directory, with the place name as the optional first
 * argument (default {@code Tokyo}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.openapi.OpenApiSample -Dexec.args=London,GB
 * }</pre>
 *
 * <p>
 * The tools read the UTCP variable {@code openweather_API_KEY} (your OpenWeatherMap API key) from
 * {@code utcp-examples/.env} or from the environment; see {@link SampleSetup}. {@code openweather_BASE_URL} is not
 * used, because the base URL comes from the {@code servers} of the document. Running it calls the real OpenWeatherMap
 * API.
 */
public final class OpenApiSample {

    /** The prefix of the tool names. */
    public static final String TOOL_PREFIX = SampleSetup.MANUAL_NAME + ".";

    private OpenApiSample() {
        throw new AssertionError("No instances");
    }

    /**
     * Looks up the weather at a place and prints it.
     *
     * @param args the place name, optional
     */
    public static void main(String[] args) {
        String placeName = SampleSetup.placeName(args);
        try (UtcpClient client = connect(SampleSetup.rootDir(), Map.of(), SampleSetup.OPENAPI_FILE)) {
            System.out.print(lookUp(client, placeName).format());
        }
    }

    /**
     * Creates a client with the tools converted from an OpenAPI description file.
     *
     * @param rootDir the root directory that holds the description and the {@code .env} file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @param openApiFile the path of the description, relative to the root directory, normally
     *     {@link SampleSetup#OPENAPI_FILE}
     * @return the client; the caller closes it
     * @throws IllegalStateException if the description cannot be read or converted
     */
    public static UtcpClient connect(Path rootDir, Map<String, String> variables, String openApiFile) {
        FileCallTemplate manual = new FileCallTemplate(SampleSetup.MANUAL_NAME, openApiFile, null, List.of("http"));
        return SampleSetup.createClient(rootDir, SampleSetup.config(variables, List.of()), manual);
    }

    /**
     * Looks up the weather at a place with the converted tools.
     *
     * @param client a client returned by {@link #connect}
     * @param placeName the place name, such as {@code London,GB}
     * @return the report
     * @throws IllegalArgumentException if no place matches the name
     * @throws io.nncdevel.utcp.exception.UtcpException if a tool call fails, for example because the API key is invalid
     */
    public static WeatherReport lookUp(UtcpClient client, String placeName) {
        return new WeatherLookup(client, TOOL_PREFIX).byPlaceName(placeName);
    }
}
