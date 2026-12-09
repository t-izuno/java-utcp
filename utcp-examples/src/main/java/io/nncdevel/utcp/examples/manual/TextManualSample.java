package io.nncdevel.utcp.examples.manual;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.weather.WeatherReport;
import io.nncdevel.utcp.text.TextCallTemplate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Passes the OpenWeatherMap UTCP manual as a string through the {@code text} protocol and looks up the weather with its
 * {@code http} tools.
 *
 * <p>
 * The {@code text} protocol suits a manual that the application already holds, for example one fetched from a database
 * or embedded in the application. This sample reads it from {@code openweather/openweather-manual.json} to keep a
 * single copy of the manual. Run it in the repository root or in the {@code utcp-examples} directory, with the place
 * name as the optional first argument (default {@code Tokyo}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.manual.TextManualSample -Dexec.args=London,GB
 * }</pre>
 *
 * <p>
 * The tools read the UTCP variables {@code openweather_API_KEY} (your OpenWeatherMap API key) and
 * {@code openweather_BASE_URL} ({@code https://api.openweathermap.org}) from {@code utcp-examples/.env} or from the
 * environment; see {@link SampleSetup}. Running it calls the real OpenWeatherMap API.
 */
public final class TextManualSample {

    private TextManualSample() {
        throw new AssertionError("No instances");
    }

    /**
     * Looks up the weather at a place and prints it.
     *
     * @param args the place name, optional
     */
    public static void main(String[] args) {
        String placeName = SampleSetup.placeName(args);
        Path rootDir = SampleSetup.rootDir();
        try (UtcpClient client = connect(rootDir, Map.of(), readManual(rootDir))) {
            System.out.print(lookUp(client, placeName).format());
        }
    }

    /**
     * Reads the manual text from {@code openweather/openweather-manual.json}.
     *
     * @param rootDir the root directory that holds the manual
     * @return the manual as JSON text
     * @throws UncheckedIOException if the file cannot be read
     */
    public static String readManual(Path rootDir) {
        Path file = rootDir.resolve(SampleSetup.MANUAL_FILE);
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the manual " + file, e);
        }
    }

    /**
     * Creates a client with the manual registered from its text.
     *
     * @param rootDir the root directory that holds the {@code .env} file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @param manualText the UTCP manual as JSON or YAML text
     * @return the client; the caller closes it
     * @throws IllegalStateException if the manual cannot be registered
     */
    public static UtcpClient connect(Path rootDir, Map<String, String> variables, String manualText) {
        TextCallTemplate manual = new TextCallTemplate(SampleSetup.MANUAL_NAME, manualText, null, null,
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
