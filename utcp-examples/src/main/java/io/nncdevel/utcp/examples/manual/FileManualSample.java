package io.nncdevel.utcp.examples.manual;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.file.FileCallTemplate;
import java.nio.file.Path;
import java.util.Map;

/**
 * Loads the OpenWeatherMap UTCP manual ({@code openweather/openweather-manual.json}) through the {@code file} protocol
 * and looks up the weather with its {@code http} tools.
 *
 * <p>
 * Run it in the repository root or in the {@code utcp-examples} directory, with the place name as the optional first
 * argument (default {@code Tokyo}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.manual.FileManualSample -Dexec.args=London,GB
 * }</pre>
 *
 * <p>
 * The tools read the UTCP variables {@code openweather_API_KEY} (your OpenWeatherMap API key) and
 * {@code openweather_BASE_URL} ({@code https://api.openweathermap.org}) from {@code utcp-examples/.env} or from the
 * environment; see {@link SampleSetup}. Running it calls the real OpenWeatherMap API.
 */
public final class FileManualSample {

    private FileManualSample() {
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
     * Creates a client with the manual registered from its file.
     *
     * @param rootDir the root directory that holds {@code openweather/openweather-manual.json} and the {@code .env}
     *     file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @return the client; the caller closes it
     * @throws IllegalStateException if the manual cannot be registered
     */
    public static UtcpClient connect(Path rootDir, Map<String, String> variables) {
        FileCallTemplate manual = new FileCallTemplate(SampleSetup.MANUAL_NAME, SampleSetup.MANUAL_FILE, null,
                OpenWeatherManual.ALLOWED_PROTOCOLS);
        return SampleSetup.createClient(rootDir, SampleSetup.config(variables, OpenWeatherManual.POST_PROCESSORS),
                manual);
    }

    /**
     * Looks up the weather at a place with the registered tools.
     *
     * @param client a client returned by {@link #connect}
     * @param placeName the place name, such as {@code London,GB}
     * @return the report
     * @throws IllegalArgumentException if no place matches the name
     * @throws io.nncdevel.utcp.exception.UtcpException if a tool call fails, for example because the API key is invalid
     */
    public static WeatherReport lookUp(UtcpClient client, String placeName) {
        return OpenWeatherManual.lookUp(client, placeName);
    }
}
