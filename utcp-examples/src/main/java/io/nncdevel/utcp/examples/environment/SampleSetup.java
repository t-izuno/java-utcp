package io.nncdevel.utcp.examples.environment;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Setup shared by the OpenWeatherMap samples.
 *
 * <p>
 * Every sample registers its manual under the name {@value #MANUAL_NAME}. UTCP variables are namespaced by the manual
 * name, so the manuals' {@code ${API_KEY}} and {@code ${BASE_URL}} are looked up as {@value #API_KEY_VARIABLE} and
 * {@value #BASE_URL_VARIABLE}: first in the variables passed to {@link #createClient}, then in the {@code .env} file of
 * the root directory, then in the environment variables of this process. Against the real API, set
 * {@value #API_KEY_VARIABLE} to your OpenWeatherMap API key and {@value #BASE_URL_VARIABLE} to
 * {@value #OPENWEATHER_BASE_URL}.
 *
 * <p>
 * The root directory holds the definition files in {@value #DEFINITIONS_DIRECTORY} and the {@code .env} file. The
 * samples use the {@code utcp-examples} module directory; see {@link #rootDir(Path)}.
 */
public final class SampleSetup {

    /** The name every sample registers its manual under. */
    public static final String MANUAL_NAME = "openweather";

    /** The namespaced UTCP variable that holds the OpenWeatherMap API key. */
    public static final String API_KEY_VARIABLE = "openweather_API_KEY";

    /** The namespaced UTCP variable that holds the base URL of the OpenWeatherMap API, without a trailing slash. */
    public static final String BASE_URL_VARIABLE = "openweather_BASE_URL";

    /** The base URL of the real OpenWeatherMap API. */
    public static final String OPENWEATHER_BASE_URL = "https://api.openweathermap.org";

    /** The directory, relative to the root directory, that holds the manual and the OpenAPI description. */
    public static final String DEFINITIONS_DIRECTORY = "openweather";

    /** The path of the UTCP manual, relative to the root directory. */
    public static final String MANUAL_FILE = DEFINITIONS_DIRECTORY + "/openweather-manual.json";

    /** The path of the OpenAPI description, relative to the root directory. */
    public static final String OPENAPI_FILE = DEFINITIONS_DIRECTORY + "/openweather-openapi.yaml";

    /** The name of the dotenv file, relative to the root directory. */
    public static final String ENV_FILE = ".env";

    /** The place a sample looks up when no place name is given. */
    public static final String DEFAULT_PLACE_NAME = "Tokyo";

    private static final String MODULE_DIRECTORY = "utcp-examples";

    private static final Logger LOG = LoggerFactory.getLogger(SampleSetup.class);

    private SampleSetup() {
        throw new AssertionError("No instances");
    }

    /**
     * Returns the place name given as the first command-line argument of a sample.
     *
     * @param args the command-line arguments
     * @return the first argument, or {@value #DEFAULT_PLACE_NAME} when there is none
     */
    public static String placeName(String[] args) {
        if (args.length == 0) {
            return DEFAULT_PLACE_NAME;
        }
        return args[0];
    }

    /**
     * Returns the root directory for a sample started in the current working directory.
     *
     * @return the root directory
     * @throws IllegalStateException if neither the working directory nor its {@code utcp-examples} subdirectory holds
     *     the definition files
     * @see #rootDir(Path)
     */
    public static Path rootDir() {
        return rootDir(Path.of("").toAbsolutePath());
    }

    /**
     * Returns the root directory for a sample started in a given working directory: the working directory itself when
     * it holds {@value #DEFINITIONS_DIRECTORY}, which is the case in the {@code utcp-examples} module directory,
     * otherwise its {@code utcp-examples} subdirectory, which is the case in the repository root.
     *
     * @param workingDirectory the working directory
     * @return the root directory, absolute
     * @throws IllegalStateException if neither directory holds the definition files
     */
    public static Path rootDir(Path workingDirectory) {
        Path base = workingDirectory.toAbsolutePath().normalize();
        for (Path candidate : List.of(base, base.resolve(MODULE_DIRECTORY))) {
            if (Files.isDirectory(candidate.resolve(DEFINITIONS_DIRECTORY))) {
                return candidate;
            }
        }
        throw new IllegalStateException("Run the sample in the repository root or in the " + MODULE_DIRECTORY
                + " directory: no " + DEFINITIONS_DIRECTORY + " directory was found under " + base);
    }

    /**
     * Returns the client configuration of the samples: the given variables, the {@code .env} file of the root
     * directory, and the given post-processors.
     *
     * @param variables variables that take precedence over the {@code .env} file and the environment, such as
     *     {@value #API_KEY_VARIABLE}; may be empty
     * @param postProcessors post-processor configurations, applied in order; may be empty
     * @return the configuration, without manuals
     */
    public static UtcpClientConfig config(Map<String, String> variables, List<Map<String, Object>> postProcessors) {
        UtcpClientConfig.Builder builder = UtcpClientConfig.builder()
                .variables(variables)
                .loadVariablesFrom(new DotEnvVariableLoader(ENV_FILE));
        postProcessors.forEach(builder::postProcessor);
        return builder.build();
    }

    /**
     * Creates a client and registers one manual with it.
     *
     * @param rootDir the root directory; relative file paths and the {@code .env} file are resolved against it
     * @param config the client configuration, without manuals
     * @param manualCallTemplate the call template of the manual
     * @return the client with the manual registered; the caller closes it
     * @throws IllegalStateException if the manual cannot be registered; the client is closed
     * @throws io.nncdevel.utcp.exception.UtcpVariableNotFoundException if a variable of the manual call template is not
     *     set; the client is closed
     */
    public static UtcpClient createClient(Path rootDir, UtcpClientConfig config, CallTemplate manualCallTemplate) {
        Objects.requireNonNull(manualCallTemplate, "manualCallTemplate");
        UtcpClient client = Utcp.createClient(rootDir, config);
        try {
            RegisterManualResult result = client.registerManual(manualCallTemplate);
            if (!result.success()) {
                throw new IllegalStateException("Cannot register the manual '" + manualCallTemplate.name() + "': "
                        + String.join("; ", result.errors()));
            }
            LOG.info("Registered manual '{}' through the {} protocol with tools {}", manualCallTemplate.name(),
                    manualCallTemplate.callTemplateType(), result.manual().tools().stream().map(Tool::name).toList());
            return client;
        } catch (RuntimeException e) {
            client.close();
            throw e;
        }
    }
}
