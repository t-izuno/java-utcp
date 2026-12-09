package io.nncdevel.utcp.examples.agent;

import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.answer;
import static io.nncdevel.utcp.examples.agent.ScriptedOllamaServer.toolCall;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.agent.EvaluationCase.ExpectedCall;
import io.nncdevel.utcp.examples.support.SampleFixture;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolCallingEvaluationTest {

    @TempDir
    Path tempDir;

    @Test
    void casesCoverAllFourToolsAndAQuestionThatNeedsNoTool() {
        assertThat(ToolCallingEvaluation.CASES).flatExtracting(EvaluationCase::expectedCalls)
                .extracting(ExpectedCall::tool)
                .containsOnly("openweather.direct_geocoding", "openweather.reverse_geocoding",
                        "openweather.current_weather", "openweather.forecast")
                .contains("openweather.direct_geocoding", "openweather.reverse_geocoding",
                        "openweather.current_weather", "openweather.forecast");
        assertThat(ToolCallingEvaluation.CASES).anyMatch(evaluationCase -> evaluationCase.expectedCalls().isEmpty());
    }

    @Test
    void runCountsOnlyTheQuestionThatNeedsNoToolForAModelThatNeverCallsTools() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith()) {
            List<Integer> passed = ToolCallingEvaluation.run(fixture.rootDir(), server.baseUrl(), List.of("model-a"),
                    new PrintStream(output, true, StandardCharsets.UTF_8));

            assertThat(passed).containsExactly(1);
            assertThat(server.requests()).hasSize(10).allSatisfy(request -> assertThat(request.get("model"))
                    .isEqualTo("model-a"));
        }
        assertThat(output.toString(StandardCharsets.UTF_8))
                .contains("## model-a")
                .contains("| # | Question | Expected | Actual calls | Result |")
                .contains("| 10 | What does the abbreviation UTC stand for? | (no tool) | (none) | pass |")
                .contains("FAIL: no successful call current_weather(lat~35.6895, lon~139.6917)")
                .contains("Passed 1 of 10");
    }

    @Test
    void runListsEachAnswerOnOneLineShortenedAfter300Characters() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(answer("Line one.\r\nLine two."),
                        answer("y".repeat(300)), answer("z".repeat(301)))) {
            ToolCallingEvaluation.run(fixture.rootDir(), server.baseUrl(), List.of("model-a"), new PrintStream(output,
                    true, StandardCharsets.UTF_8));
        }
        assertThat(output.toString(StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n"))
                .contains("Answers:\n\n1. Line one. Line two.\n2. " + "y".repeat(300) + "\n3. " + "z".repeat(300)
                        + "...\n4. Done.\n");
    }

    @Test
    void runPassesTheFirstQuestionWhenTheModelCallsTheCurrentWeatherNearTokyo() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (SampleFixture fixture = SampleFixture.start(tempDir);
                ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(toolCall(
                        "openweather.current_weather", "{\"lat\":35.68,\"lon\":139.76}"), answer("Clear sky."),
                        toolCall("openweather.forecast", "{\"lat\":35.68}"))) {
            List<Integer> passed = ToolCallingEvaluation.run(fixture.rootDir(), server.baseUrl(), List.of("model-a",
                    "model-b"), new PrintStream(output, true, StandardCharsets.UTF_8));

            assertThat(passed).containsExactly(2, 1);
        }
        assertThat(output.toString(StandardCharsets.UTF_8))
                .contains("| current_weather{lat=35.68, lon=139.76} | pass |")
                .contains("forecast{lat=35.68} (failed) | FAIL: unexpected call of openweather.forecast |");
    }
}
