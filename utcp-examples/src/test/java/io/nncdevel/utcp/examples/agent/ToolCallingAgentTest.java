package io.nncdevel.utcp.examples.agent;

import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.answer;
import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.toolCall;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.manual.FileManualSample;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.text.TextCallTemplate;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolCallingAgentTest {

    private static final JsonCodec JSON = JacksonJsonCodec.create();

    @TempDir
    Path tempDir;

    private SampleFixture fixture;
    private UtcpClient client;

    @BeforeEach
    void connectToTheStub() {
        fixture = SampleFixture.start(tempDir);
        client = FileManualSample.connect(fixture.rootDir(), Map.of());
    }

    @AfterEach
    void close() {
        client.close();
        fixture.close();
    }

    @Test
    void askOffersEveryToolWithItsNameDescriptionAndInputsAsParameters() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith()) {
            ask(server, "Hello", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(functionNames(server)).containsExactlyInAnyOrder("openweather.direct_geocoding",
                    "openweather.reverse_geocoding", "openweather.current_weather", "openweather.forecast");
            Tool forecast = client.searchTools("forecast", 1).get(0);
            assertThat(server.objects(0, "tools")).contains(Map.of("type", "function", "function", Map.of(
                    "name", "openweather.forecast",
                    "description", forecast.description(),
                    "parameters", forecast.inputs().toMap())));
        }
    }

    @Test
    void askOffersOnlyTheBestMatchesOfTheToolSearchWhenToolsAreLimited() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith()) {
            ask(server, "forecast", 1, 8);

            assertThat(functionNames(server)).containsExactly("openweather.forecast");
        }
    }

    @Test
    void askOffersAnEmptyObjectSchemaForAToolWithoutInputs() {
        String manual = "{\"utcp_version\":\"1.1.0\",\"manual_version\":\"1.0.0\",\"tools\":[{\"name\":\"ping\","
                + "\"description\":\"Checks the service\",\"tool_call_template\":{\"call_template_type\":\"http\","
                + "\"name\":\"demo\",\"http_method\":\"GET\",\"url\":\"http://127.0.0.1:1/ping\"}}]}";
        try (UtcpClient textClient = Utcp.createClient(tempDir, UtcpClientConfig.builder().build());
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith();
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JSON, Duration.ofSeconds(10))) {
            textClient.registerManual(new TextCallTemplate("demo", manual, null, null, List.of("http")));

            new ToolCallingAgent(textClient, chat, JSON, ToolCallingAgent.ALL_TOOLS, 8).ask("ping");

            assertThat(server.requests().get(0).get("tools")).isEqualTo(List.of(Map.of("type", "function",
                    "function", Map.of("name", "demo.ping", "description", "Checks the service", "parameters",
                            Map.of("type", "object", "properties", Map.of())))));
        }
    }

    @Test
    void askStartsWithASystemMessageAndTheQuestion() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith()) {
            ask(server, "What is the weather in Tokyo?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(server.objects(0, "messages")).extracting(message -> message.get("role"))
                    .containsExactly("system", "user");
            assertThat(server.objects(0, "messages").get(1)).containsEntry("content",
                    "What is the weather in Tokyo?");
        }
    }

    @Test
    void askReturnsTheAnswerWithoutToolCallsWhenTheModelAnswersRightAway() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(answer("UTC means Coordinated "
                + "Universal Time."))) {
            AgentResult result = ask(server, "What does UTC stand for?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result).isEqualTo(new AgentResult(Outcome.ANSWERED, "UTC means Coordinated Universal Time.",
                    List.of()));
        }
    }

    @Test
    void askCallsTheRequestedToolAndSendsTheResultBackBeforeTheAnswer() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.current_weather",
                "{\"lat\":35.69,\"lon\":139.69,\"units\":\"metric\"}"), answer("Clear sky, 18.5 C."))) {
            AgentResult result = ask(server, "Weather in Tokyo?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result).isEqualTo(new AgentResult(Outcome.ANSWERED, "Clear sky, 18.5 C.", List.of(
                    new ToolCall("openweather.current_weather", Map.of("lat", 35.69, "lon", 139.69, "units",
                            "metric"), true))));
            assertThat(fixture.stub().requests()).singleElement().satisfies(request -> {
                assertThat(request.path()).isEqualTo("/data/2.5/weather");
                assertThat(request.parameter("units")).hasValue("metric");
            });
            List<Map<String, Object>> messages = server.objects(1, "messages");
            assertThat(messages.get(2)).containsEntry("role", "assistant").containsKey("tool_calls");
            assertThat(messages.get(3)).containsEntry("role", "tool")
                    .containsEntry("tool_name", "openweather.current_weather")
                    .hasEntrySatisfying("content", content -> assertThat((String) content).contains("clear sky"));
        }
    }

    @Test
    void askLogsTheToolNameAndArgumentNamesButNotArgumentValues() {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.direct_geocoding",
                "{\"q\":\"Tokyo,JP\",\"limit\":1}"))) {
            System.setErr(new PrintStream(log, true, StandardCharsets.UTF_8));
            ask(server, "Where is Tokyo?", ToolCallingAgent.ALL_TOOLS, 8);
        } finally {
            System.setErr(originalErr);
        }
        assertThat(log.toString(StandardCharsets.UTF_8))
                .contains("Calling openweather.direct_geocoding with arguments [q, limit]")
                .doesNotContain("Tokyo,JP");
    }

    @Test
    void askParsesArgumentsSentAsAJsonString() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.direct_geocoding",
                JSON.writeJson("{\"q\":\"London,GB\",\"limit\":1}")))) {
            AgentResult result = ask(server, "Where is London?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("openweather.direct_geocoding", Map.of("q",
                    "London,GB", "limit", 1), true));
        }
    }

    @Test
    void askCallsAToolWithoutArgumentsWithAnEmptyMap() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(
                "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":"
                        + "\"openweather.reverse_geocoding\"}}]}")) {
            AgentResult result = ask(server, "Where am I?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("openweather.reverse_geocoding", Map.of(),
                    false));
        }
    }

    @Test
    void askReportsArgumentsThatAreAnInvalidJsonStringToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.forecast",
                JSON.writeJson("{lat: 35")))) {
            AgentResult result = ask(server, "Forecast?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("openweather.forecast", Map.of(), false));
            assertThat(server.lastMessage()).containsEntry("tool_name", "openweather.forecast")
                    .containsEntry("content", "Error: the arguments of a tool call must be a JSON object");
            assertThat(fixture.stub().requests()).isEmpty();
        }
    }

    @Test
    void askReportsArgumentsThatAreNeitherAnObjectNorAStringToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.forecast",
                "[35, 139]"))) {
            AgentResult result = ask(server, "Forecast?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("openweather.forecast", Map.of(), false));
            assertThat(server.lastMessage()).containsEntry("content",
                    "Error: the arguments of a tool call must be a JSON object");
        }
    }

    @Test
    void askReportsAToolCallWithoutAFunctionNameToTheModelWithoutCallingAnything() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(
                "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":{\"arguments\":{}}}]}")) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result).isEqualTo(new AgentResult(Outcome.ANSWERED, ScriptedOllamaServer.FINAL_ANSWER, List
                    .of()));
            assertThat(server.lastMessage()).isEqualTo(Map.of("role", "tool", "content",
                    "Error: malformed tool call; expected function.name and function.arguments"));
        }
    }

    @Test
    void askReportsAToolCallWhoseFunctionIsNotAnObjectToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(
                "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[{\"function\":\"current_weather\"}]}")) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).isEmpty();
            assertThat(server.lastMessage()).containsEntry("content",
                    "Error: malformed tool call; expected function.name and function.arguments");
        }
    }

    @Test
    void askSendsATextResultOfAToolBackToTheModelAsIs() throws IOException {
        HttpServer textServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        textServer.createContext("/ping", exchange -> {
            byte[] body = "pong".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        textServer.start();
        String manual = "{\"utcp_version\":\"1.1.0\",\"manual_version\":\"1.0.0\",\"tools\":[{\"name\":\"ping\","
                + "\"description\":\"Checks the service\",\"tool_call_template\":{\"call_template_type\":\"http\","
                + "\"name\":\"demo\",\"http_method\":\"GET\",\"url\":\"http://127.0.0.1:"
                + textServer.getAddress().getPort() + "/ping\"}}]}";
        try (UtcpClient textClient = Utcp.createClient(tempDir, UtcpClientConfig.builder().build());
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("demo.ping", "{}"));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JSON, Duration.ofSeconds(10))) {
            textClient.registerManual(new TextCallTemplate("demo", manual, null, null, List.of("http")));

            new ToolCallingAgent(textClient, chat, JSON, ToolCallingAgent.ALL_TOOLS, 8).ask("ping");

            assertThat(server.lastMessage()).isEqualTo(Map.of("role", "tool", "tool_name", "demo.ping", "content",
                    "pong"));
        } finally {
            textServer.stop(0);
        }
    }

    @Test
    void askReportsAToolCallThatIsNotAnObjectToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(
                "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[\"current_weather\"]}")) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).isEmpty();
            assertThat(server.lastMessage()).containsEntry("content",
                    "Error: malformed tool call; expected function.name and function.arguments");
        }
    }

    @Test
    void askReportsAToolThatWasNotOfferedToTheModelWithoutCallingIt() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("current_weather",
                "{\"lat\":35.69,\"lon\":139.69}"))) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("current_weather", Map.of("lat", 35.69,
                    "lon", 139.69), false));
            assertThat(server.lastMessage()).containsEntry("tool_name", "current_weather")
                    .hasEntrySatisfying("content", content -> assertThat((String) content).startsWith(
                            "Error: unknown tool 'current_weather'; the available tools are [openweather."));
            assertThat(fixture.stub().requests()).isEmpty();
        }
    }

    @Test
    void askReportsAFailedToolCallToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall("openweather.current_weather",
                "{\"lat\":135,\"lon\":139.69}"))) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).containsExactly(new ToolCall("openweather.current_weather", Map.of("lat",
                    135, "lon", 139.69), false));
            assertThat(server.lastMessage()).hasEntrySatisfying("content", content -> assertThat((String) content)
                    .startsWith("Error: ").contains("400"));
        }
    }

    @Test
    void askGivesUpWhenTheModelStillCallsToolsAtTheRoundLimit() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.alwaysReplyingWith(toolCall(
                "openweather.direct_geocoding", "{\"q\":\"Tokyo\"}"))) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 2);

            assertThat(result.outcome()).isEqualTo(Outcome.ROUND_LIMIT_REACHED);
            assertThat(result.answer()).isEmpty();
            assertThat(result.toolCalls()).hasSize(2);
            assertThat(server.requests()).hasSize(2);
        }
    }

    @Test
    void constructorRefusesARoundLimitBelowOne() {
        try (OllamaChat chat = new OllamaChat(OllamaChat.DEFAULT_BASE_URL, "qwen3:14b", JSON, Duration.ofSeconds(
                10))) {
            assertThatThrownBy(() -> new ToolCallingAgent(client, chat, JSON, ToolCallingAgent.ALL_TOOLS, 0))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("maxRounds must be at least 1: 0");
        }
    }

    private AgentResult ask(ScriptedOllamaServer server, String question, int toolLimit, int maxRounds) {
        try (OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JSON, Duration.ofSeconds(10))) {
            return new ToolCallingAgent(client, chat, JSON, toolLimit, maxRounds).ask(question);
        }
    }

    private static List<Object> functionNames(ScriptedOllamaServer server) {
        return server.objects(0, "tools").stream().map(tool -> ScriptedOllamaServer.object(tool.get("function"))
                .get("name")).toList();
    }
}
