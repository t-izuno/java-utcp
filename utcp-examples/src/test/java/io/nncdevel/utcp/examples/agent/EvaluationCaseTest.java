package io.nncdevel.utcp.examples.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.Near;
import io.nncdevel.utcp.examples.agent.EvaluationCase.ExpectedCall;
import io.nncdevel.utcp.examples.agent.EvaluationCase.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EvaluationCaseTest {

    /** Expects a current weather call near Tokyo, and allows direct geocoding. */
    private static final EvaluationCase WEATHER_IN_TOKYO = new EvaluationCase("Weather in Tokyo?", List.of(
            new ExpectedCall("openweather.current_weather", List.of(new Near("lat", 35.69, 0.5), new Near("lon",
                    139.69, 0.5)))),
            Set.of("openweather.direct_geocoding"));

    private static final EvaluationCase NO_TOOL = new EvaluationCase("What does UTC stand for?", List.of(), Set.of());

    @Test
    void judgePassesWhenTheExpectedCallSucceededWithMatchingArguments() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(new ToolCall("openweather.current_weather", Map.of("lat",
                35.7, "lon", 139.7), true)));

        assertThat(verdict).isEqualTo(Verdict.PASS);
    }

    @Test
    void judgePassesWhenAnOptionalToolWasAlsoCalled() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(
                new ToolCall("openweather.direct_geocoding", Map.of("q", "Tokyo"), true),
                new ToolCall("openweather.current_weather", Map.of("lat", 35.7, "lon", 139.7), true)));

        assertThat(verdict.passed()).isTrue();
    }

    @Test
    void judgePassesWhenAFailedCallWasRetriedWithMatchingArguments() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(
                new ToolCall("openweather.current_weather", Map.of("lat", "35.7"), false),
                new ToolCall("openweather.current_weather", Map.of("lat", 35.7, "lon", 139.7), true)));

        assertThat(verdict.passed()).isTrue();
    }

    @Test
    void judgeFailsWhenTheModelGaveNoFinalAnswer() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(new AgentResult(Outcome.ROUND_LIMIT_REACHED, "", List.of(
                new ToolCall("openweather.current_weather", Map.of("lat", 35.7, "lon", 139.7), true))));

        assertThat(verdict).isEqualTo(new Verdict(false, "no final answer within the round limit"));
    }

    @Test
    void judgeFailsWhenAToolOutsideTheExpectedAndOptionalOnesWasCalled() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(
                new ToolCall("openweather.current_weather", Map.of("lat", 35.7, "lon", 139.7), true),
                new ToolCall("openweather.forecast", Map.of("lat", 35.7, "lon", 139.7), true),
                new ToolCall("openweather.forecast", Map.of("lat", 35.7, "lon", 139.7), true)));

        assertThat(verdict).isEqualTo(new Verdict(false, "unexpected call of openweather.forecast"));
    }

    @Test
    void judgeFailsWhenTheExpectedToolWasCalledWithOtherArguments() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(new ToolCall("openweather.current_weather", Map.of("lat",
                51.5, "lon", -0.13), true)));

        assertThat(verdict).isEqualTo(new Verdict(false,
                "no successful call current_weather(lat~35.69, lon~139.69)"));
    }

    @Test
    void judgeFailsWhenTheExpectedCallFailed() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered(new ToolCall("openweather.current_weather", Map.of("lat",
                35.7, "lon", 139.7), false)));

        assertThat(verdict.passed()).isFalse();
    }

    @Test
    void judgeFailsWhenTheExpectedToolWasNotCalled() {
        Verdict verdict = WEATHER_IN_TOKYO.judge(answered());

        assertThat(verdict.passed()).isFalse();
    }

    @Test
    void judgePassesAQuestionThatNeedsNoToolWhenNoToolWasCalled() {
        assertThat(NO_TOOL.judge(answered()).passed()).isTrue();
    }

    @Test
    void judgeFailsAQuestionThatNeedsNoToolWhenAToolWasCalled() {
        Verdict verdict = NO_TOOL.judge(answered(new ToolCall("openweather.direct_geocoding", Map.of("q", "UTC"),
                true)));

        assertThat(verdict).isEqualTo(new Verdict(false, "unexpected call of openweather.direct_geocoding"));
    }

    @Test
    void describeExpectedJoinsTheExpectedCalls() {
        EvaluationCase twoCalls = new EvaluationCase("Weather and forecast in Tokyo?", List.of(
                new ExpectedCall("openweather.current_weather", List.of(new Near("lat", 35.69, 0.5))),
                new ExpectedCall("openweather.forecast", List.of())), Set.of());

        assertThat(twoCalls.describeExpected()).isEqualTo("current_weather(lat~35.69) + forecast()");
    }

    @Test
    void describeExpectedNamesAQuestionThatNeedsNoTool() {
        assertThat(NO_TOOL.describeExpected()).isEqualTo("(no tool)");
    }

    private static AgentResult answered(ToolCall... calls) {
        return new AgentResult(Outcome.ANSWERED, "An answer.", List.of(calls));
    }
}
