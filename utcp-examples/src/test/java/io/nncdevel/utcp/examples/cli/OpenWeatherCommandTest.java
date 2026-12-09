package io.nncdevel.utcp.examples.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs the command in this JVM; {@link CliSampleTest} runs it as a child process through the cli protocol. */
class OpenWeatherCommandTest {

    private static final String KEY = "command-test-key";

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private OpenWeatherStubServer stub;

    @BeforeEach
    void start() {
        stub = new OpenWeatherStubServer(KEY);
        stub.start();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    @Test
    void eachSubcommandWritesTheJsonResponse() {
        assertThat(run("direct_geocoding", "London,GB", "1")).isZero();
        assertThat(run("reverse_geocoding", "35.7", "139.7", "1")).isZero();
        assertThat(run("current_weather", "40.7", "-74.0", "imperial")).isZero();
        assertThat(run("forecast", "51.5", "-0.12", "metric", "3")).isZero();

        assertThat(out()).hasSize(4);
        assertThat(out().get(0)).contains("\"name\":\"London\"");
        assertThat(out().get(1)).contains("\"name\":\"Tokyo\"");
        assertThat(out().get(2)).contains("\"name\":\"New York\"");
        assertThat(out().get(3)).contains("\"cnt\":3");
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(stub.requests()).allSatisfy(request -> assertThat(request.parameter("appid")).hasValue(KEY));
    }

    @Test
    void anApiErrorExitsWithOneAndWritesToStandardError() {
        int status = OpenWeatherCommand.run(List.of("current_weather", "1", "2", "metric"), Map.of(
                OpenWeatherClient.API_KEY_ENV, "wrong", OpenWeatherClient.BASE_URL_ENV, stub.baseUrl()), stream(out),
                stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_API_ERROR);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("401").contains("Invalid API key");
        assertThat(out.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    void anUnreachableServerExitsWithOne() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }

        int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(
                OpenWeatherClient.API_KEY_ENV, KEY, OpenWeatherClient.BASE_URL_ENV, "http://127.0.0.1:" + port),
                stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_API_ERROR);
    }

    @Test
    void usageErrorsExitWithTwo() {
        assertThat(run()).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(run("unknown")).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(run("forecast", "1", "2")).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Usage: OpenWeatherCommand manual").contains(
                "OpenWeatherCommand forecast <lat> <lon> <units> <cnt>");
    }

    @Test
    void missingSettingsExitWithTwo() {
        int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(), stream(out), stream(
                err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains(OpenWeatherClient.BASE_URL_ENV);
    }

    @Test
    void manualDescribesEachSubcommandAsACliTool() {
        int status = OpenWeatherCommand.run(List.of("manual"), Map.of(OpenWeatherCommand.JAVA_ENV, "/jdk/bin/java",
                OpenWeatherCommand.CLASS_PATH_ENV, "/classes"), stream(out), stream(err));

        assertThat(status).isZero();
        Map<String, Object> manual = JacksonJsonCodec.create().parseJsonObject(out.toString(StandardCharsets.UTF_8));
        assertThat(manual).extractingByKey("tools").asInstanceOf(InstanceOfAssertFactories.LIST).hasSize(4);
        assertThat(manual).extractingByKey("tools").asInstanceOf(InstanceOfAssertFactories.LIST).element(3)
                .asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsEntry("name", "forecast")
                .extractingByKey("inputs").asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsEntry("required", List.of("lat", "lon", "units", "cnt"));
        assertThat(manual).extractingByKey("tools").asInstanceOf(InstanceOfAssertFactories.LIST).element(3)
                .asInstanceOf(InstanceOfAssertFactories.MAP)
                .extractingByKey("tool_call_template").asInstanceOf(InstanceOfAssertFactories.MAP)
                .containsEntry("call_template_type", "cli")
                .containsEntry("commands", List.of(Map.of("command", OpenWeatherCommand.launchCommand()
                        + " forecast UTCP_ARG_lat_UTCP_END UTCP_ARG_lon_UTCP_END UTCP_ARG_units_UTCP_END"
                        + " UTCP_ARG_cnt_UTCP_END")))
                .containsEntry("env_vars", Map.of(OpenWeatherCommand.JAVA_ENV, "/jdk/bin/java",
                        OpenWeatherCommand.CLASS_PATH_ENV, "/classes", OpenWeatherClient.API_KEY_ENV, "${API_KEY}",
                        OpenWeatherClient.BASE_URL_ENV, "${BASE_URL}"));
    }

    @Test
    void manualNeedsTheJavaAndClassPathVariables() {
        int status = OpenWeatherCommand.run(List.of("manual"), Map.of(OpenWeatherCommand.JAVA_ENV, "/jdk/bin/java"),
                stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains(OpenWeatherCommand.CLASS_PATH_ENV);
    }

    @Test
    void theLaunchCommandReadsTheJavaExecutableAndClassPathFromTheEnvironment() {
        assertThat(OpenWeatherCommand.launchCommand()).isEqualTo("\"$OPENWEATHER_JAVA\" -cp"
                + " \"$OPENWEATHER_CLASSPATH\" io.nncdevel.utcp.examples.cli.OpenWeatherCommand");
    }

    private int run(String... args) {
        return OpenWeatherCommand.run(List.of(args), Map.of(OpenWeatherClient.API_KEY_ENV, KEY,
                OpenWeatherClient.BASE_URL_ENV, stub.baseUrl()), stream(out), stream(err));
    }

    private List<String> out() {
        return out.toString(StandardCharsets.UTF_8).lines().toList();
    }

    private static PrintStream stream(ByteArrayOutputStream buffer) {
        return new PrintStream(buffer, true, StandardCharsets.UTF_8);
    }
}
