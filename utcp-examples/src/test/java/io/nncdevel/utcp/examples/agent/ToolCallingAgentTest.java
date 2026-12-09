package io.nncdevel.utcp.examples.agent;

import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.answer;
import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.toolCall;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.manual.FileManualSample;
import io.nncdevel.utcp.examples.support.SampleFixture;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.text.TextCallTemplate;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.InstanceOfAssertFactories;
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

            List<?> tools = (List<?>) server.requests().get(0).get("tools");
            assertThat(tools).hasSize(4);
            assertThat(tools).extracting(tool -> ((Map<?, ?>) ((Map<?, ?>) tool).get("function")).get("name"))
                    .containsExactlyInAnyOrder("openweather.direct_geocoding", "openweather.reverse_geocoding",
                            "openweather.current_weather", "openweather.forecast");
            Map<?, ?> forecast = tools.stream().map(tool -> (Map<?, ?>) tool)
                    .filter(tool -> ((Map<?, ?>) tool.get("function")).get("name").equals("openweather.forecast"))
                    .findFirst().orElseThrow();
            assertThat(forecast.get("type")).isEqualTo("function");
            Map<?, ?> function = (Map<?, ?>) forecast.get("function");
            assertThat(function.get("description")).isEqualTo(client.searchTools("forecast", 1).get(0).description());
            assertThat(function.get("parameters")).isEqualTo(client.searchTools("forecast", 1).get(0).inputs()
                    .toMap());
        }
    }

    @Test
    void askOffersOnlyTheBestMatchesOfTheToolSearchWhenToolsAreLimited() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith()) {
            ask(server, "forecast", 1, 8);

            assertThat(server.requests().get(0).get("tools")).asInstanceOf(InstanceOfAssertFactories.LIST)
                    .singleElement()
                    .extracting(tool -> ((Map<?, ?>) ((Map<?, ?>) tool).get("function")).get("name"))
                    .isEqualTo("openweather.forecast");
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

            assertThat(server.requests().get(0).get("messages")).asInstanceOf(InstanceOfAssertFactories.LIST)
                    .extracting(message -> ((Map<?, ?>) message).get("role"), message -> ((Map<?, ?>) message).get(
                            "content"))
                    .last().isEqualTo(tuple("user", "What is the weather in Tokyo?"));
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
            List<?> messages = (List<?>) server.requests().get(1).get("messages");
            assertThat((Map<?, ?>) messages.get(2)).containsEntry("role", "assistant").containsKey("tool_calls");
            assertThat((Map<?, ?>) messages.get(3)).containsEntry("role", "tool")
                    .containsEntry("tool_name", "openweather.current_weather")
                    .hasEntrySatisfying("content", content -> assertThat((String) content).contains("clear sky"));
        }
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
            assertThat(lastToolMessage(server)).containsEntry("tool_name", "openweather.forecast")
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
            assertThat(lastToolMessage(server)).containsEntry("content",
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
            assertThat(lastToolMessage(server)).isEqualTo(Map.of("role", "tool", "content",
                    "Error: malformed tool call; expected function.name and function.arguments"));
        }
    }

    @Test
    void askReportsAToolCallThatIsNotAnObjectToTheModel() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(
                "{\"role\":\"assistant\",\"content\":\"\",\"tool_calls\":[\"current_weather\"]}")) {
            AgentResult result = ask(server, "Weather?", ToolCallingAgent.ALL_TOOLS, 8);

            assertThat(result.toolCalls()).isEmpty();
            assertThat(lastToolMessage(server)).containsEntry("content",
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
            assertThat(lastToolMessage(server)).containsEntry("tool_name", "current_weather")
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
            assertThat(lastToolMessage(server)).hasEntrySatisfying("content", content -> assertThat((String) content)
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

    /** Returns the last message of the last request, which follows the tool calls of the previous reply. */
    private static Map<?, ?> lastToolMessage(ScriptedOllamaServer server) {
        List<Map<String, Object>> requests = server.requests();
        List<?> messages = (List<?>) requests.get(requests.size() - 1).get("messages");
        return (Map<?, ?>) messages.get(messages.size() - 1);
    }
}
