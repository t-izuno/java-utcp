package io.nncdevel.utcp.examples.agent;

import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.answer;
import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.toolCall;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OllamaAgentSampleTest {

    @TempDir
    Path tempDir;

    @Test
    void askWithStubLetsTheModelCallTheToolsOfTheManualAgainstALocalStub() {
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.direct_geocoding", "{\"q\":\"London,GB\",\"limit\":1}"),
                        answer("London is at "
                                + "51.5085, -0.1257."))) {
            AgentResult result = OllamaAgentSample.askWithStub(fixture.rootDir(), server.baseUrl(), "qwen3:14b",
                    "Where is London?");

            assertThat(result).isEqualTo(new AgentResult(Outcome.ANSWERED, "London is at 51.5085, -0.1257.", List.of(
                    new ToolCall("openweather.direct_geocoding", Map.of("q", "London,GB", "limit", 1), true))));
            assertThat(fixture.stub().requests()).isEmpty();
        }
    }

    @Test
    void askUsesTheVariablesOfTheEnvFile() {
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.direct_geocoding", "{\"q\":\"Tokyo\"}"))) {
            AgentResult result = OllamaAgentSample.ask(fixture.rootDir(), Map.of(), server.baseUrl(), "qwen3:14b",
                    "Where is Tokyo?");

            assertThat(result.toolCalls()).extracting(ToolCall::succeeded).containsExactly(true);
            assertThat(fixture.stub().requests()).singleElement().satisfies(request -> assertThat(request.parameter(
                    "q")).hasValue("Tokyo"));
        }
    }

    @Test
    void run_withStubOptionAndQuestion_asksTheQuestionWithToolsThatCallAStartedStubAndPrintsTheOutcome() {
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.direct_geocoding", "{\"q\":\"London,GB\"}"), answer("In England."))) {
            String printed = run(List.of("--stub", "Where", "is", "London?"), Map.of("OLLAMA_BASE_URL", server
                    .baseUrl(), "OLLAMA_MODEL", "gpt-oss:20b"), fixture.rootDir());

            assertThat(printed).isEqualTo("""
                    Model: gpt-oss:20b
                    Question: Where is London?
                    Tool call: openweather.direct_geocoding {q=London,GB}
                    Answer: In England.
                    """);
            assertThat(server.requests()).extracting(request -> request.get("model")).containsExactly("gpt-oss:20b",
                    "gpt-oss:20b");
            assertThat(fixture.stub().requests()).isEmpty();
        }
    }

    @Test
    void run_withoutArguments_asksTheDefaultQuestionOfTheDefaultModelWithTheVariablesOfTheEnvFile() {
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.direct_geocoding", "{\"q\":\"Tokyo\"}"))) {
            String printed = run(List.of(), Map.of("OLLAMA_BASE_URL", server.baseUrl()), fixture.rootDir());

            assertThat(printed).startsWith("""
                    Model: qwen3:14b
                    Question: What is the weather in Tokyo now, and will it rain tomorrow?
                    """);
            assertThat(fixture.stub().requests()).singleElement().satisfies(request -> assertThat(request.parameter(
                    "q")).hasValue("Tokyo"));
        }
    }

    @Test
    void run_withQuestionNotStartingWithTheStubOption_asksItWithTheVariablesOfTheEnvFile() {
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.direct_geocoding", "{\"q\":\"Paris\"}"))) {
            String printed = run(List.of("Weather", "--stub"), Map.of("OLLAMA_BASE_URL", server.baseUrl()), fixture
                    .rootDir());

            assertThat(printed).contains("Question: Weather --stub\n");
            assertThat(fixture.stub().requests()).singleElement().satisfies(request -> assertThat(request.parameter(
                    "q")).hasValue("Paris"));
        }
    }

    @Test
    void printShowsTheToolCallsAndTheAnswer() {
        AgentResult result = new AgentResult(Outcome.ANSWERED, "Clear sky.", List.of(
                new ToolCall("openweather.direct_geocoding", Map.of("q", "Tokyo"), true),
                new ToolCall("openweather.current_weather", Map.of("lat", 999), false)));

        assertThat(printed(result)).isEqualTo("""
                Model: qwen3:14b
                Question: Weather in Tokyo?
                Tool call: openweather.direct_geocoding {q=Tokyo}
                Tool call: openweather.current_weather {lat=999} (failed)
                Answer: Clear sky.
                """);
    }

    @Test
    void printTellsWhenTheModelGaveNoAnswerWithinTheRoundLimit() {
        AgentResult result = new AgentResult(Outcome.ROUND_LIMIT_REACHED, "", List.of());

        assertThat(printed(result)).endsWith("No answer within 8 rounds\n");
    }

    @Test
    void ollamaBaseUrlIsTheEnvironmentVariableWhenSet() {
        assertThat(OllamaAgentSample.ollamaBaseUrl(Map.of("OLLAMA_BASE_URL", "http://127.0.0.1:8080"))).isEqualTo(
                "http://127.0.0.1:8080");
    }

    @Test
    void ollamaBaseUrlIsTheLocalDefaultWhenNotSet() {
        assertThat(OllamaAgentSample.ollamaBaseUrl(Map.of())).isEqualTo("http://127.0.0.1:11434");
    }

    private static String run(List<String> args, Map<String, String> env, Path rootDir) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OllamaAgentSample.run(args, env, rootDir, new PrintStream(output, true, StandardCharsets.UTF_8));
        return output.toString(StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n");
    }

    private static String printed(AgentResult result) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        OllamaAgentSample.print("qwen3:14b", "Weather in Tokyo?", result, new PrintStream(output, true,
                StandardCharsets.UTF_8));
        return output.toString(StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n");
    }
}
