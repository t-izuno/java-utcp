package io.nncdevel.utcp.examples.cli;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.UtcpVersion;
import io.nncdevel.utcp.examples.owm.OpenWeatherClient;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.examples.stub.RedirectingServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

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

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "direct_geocoding London,GB 1|\"name\":\"London\"",
            "reverse_geocoding 35.7 139.7 1|\"name\":\"Tokyo\"",
            "current_weather 40.7 -74.0 imperial|\"name\":\"New York\"",
            "forecast 51.5 -0.12 metric 3|\"cnt\":3"})
    void run_withSubcommandAndItsArguments_writesTheJsonResponseAndExitsWithZero(String commandLine,
            String expected) {
        int status = run(commandLine.split(" "));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_OK);
        assertThat(out()).singleElement().asString().contains(expected);
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(stub.requests()).singleElement().satisfies(request -> assertThat(request.parameter("appid"))
                .hasValue(KEY));
    }

    @Test
    void run_withKeyTheApiRejects_writesTheErrorAndExitsWithOne() {
        int status = OpenWeatherCommand.run(List.of("current_weather", "1", "2", "metric"), Map.of(
                OpenWeatherClient.API_KEY_ENV, "wrong", OpenWeatherClient.BASE_URL_ENV, stub.baseUrl()), stream(out),
                stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_API_ERROR);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("401").contains("Invalid API key");
        assertThat(out.toString(StandardCharsets.UTF_8)).isEmpty();
    }

    @Test
    void run_withUnreachableServer_exitsWithOne() throws IOException {
        int port;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }

        int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(
                OpenWeatherClient.API_KEY_ENV, KEY, OpenWeatherClient.BASE_URL_ENV, "http://127.0.0.1:" + port),
                stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_API_ERROR);
    }

    static Stream<List<String>> wrongArguments() {
        return Stream.of(List.of(), List.of("unknown"), List.of("forecast", "1", "2"));
    }

    @ParameterizedTest
    @MethodSource("wrongArguments")
    void run_withWrongArguments_writesTheUsageAndExitsWithTwo(List<String> args) {
        int status = run(args.toArray(String[]::new));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("Usage: OpenWeatherCommand manual").contains(
                "OpenWeatherCommand forecast <lat> <lon> <units> <cnt>");
    }

    @Test
    void run_withBaseUrlOutsideTheTrustBoundary_reportsItAndExitsWithTwo() {
        int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(
                OpenWeatherClient.API_KEY_ENV, KEY, OpenWeatherClient.BASE_URL_ENV, "http://api.example.com"),
                stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("not allowed");
    }

    @Test
    void run_whenTheServerRedirectsOutsideTheTrustBoundary_reportsItAndExitsWithOne() {
        try (RedirectingServer redirecting = RedirectingServer.redirectingTo("http://api.example.com/geo")) {
            int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(
                    OpenWeatherClient.API_KEY_ENV, KEY, OpenWeatherClient.BASE_URL_ENV, redirecting.baseUrl()),
                    stream(out), stream(err));

            assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_API_ERROR);
            assertThat(err.toString(StandardCharsets.UTF_8)).contains("not allowed");
        }
    }

    @Test
    void run_withoutSettings_namesTheMissingVariableAndExitsWithTwo() {
        int status = OpenWeatherCommand.run(List.of("direct_geocoding", "Tokyo", "1"), Map.of(), stream(out), stream(
                err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains(OpenWeatherClient.BASE_URL_ENV);
    }

    @Test
    void run_withManualSubcommand_describesEachSubcommandAsACliTool() {
        int status = OpenWeatherCommand.run(List.of("manual"), Map.of(OpenWeatherCommand.JAVA_ENV, "/jdk/bin/java",
                OpenWeatherCommand.CLASS_PATH_ENV, "/classes"), stream(out), stream(err));

        assertThat(status).isZero();
        Map<String, Object> manual = JacksonJsonCodec.create().parseJsonObject(out.toString(StandardCharsets.UTF_8));
        assertThat(manual).containsEntry("utcp_version", UtcpVersion.SPEC_VERSION);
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
    void run_withManualSubcommandWithoutClassPath_namesTheVariableAndExitsWithTwo() {
        int status = OpenWeatherCommand.run(List.of("manual"), Map.of(OpenWeatherCommand.JAVA_ENV, "/jdk/bin/java"),
                stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains(OpenWeatherCommand.CLASS_PATH_ENV);
    }

    @Test
    void run_withManualSubcommandAndBlankJavaExecutable_namesTheVariableAndExitsWithTwo() {
        int status = OpenWeatherCommand.run(List.of("manual"), Map.of(OpenWeatherCommand.JAVA_ENV, " ",
                OpenWeatherCommand.CLASS_PATH_ENV, "/app/classes"), stream(out), stream(err));

        assertThat(status).isEqualTo(OpenWeatherCommand.EXIT_USAGE);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains(OpenWeatherCommand.JAVA_ENV);
    }

    @Test
    void launchCommand_readsTheJavaExecutableAndClassPathFromTheEnvironment() {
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
