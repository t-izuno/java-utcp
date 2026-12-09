package io.nncdevel.utcp.examples.agent;

import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A question of the evaluation with the tool calls a model should make to answer it.
 *
 * <p>
 * A model passes when it gives a final answer, every expected call was made with arguments that satisfy its checks and
 * returned a result, and it called no tool other than the expected and the optional ones. Optional tools are steps a
 * model may reasonably take or skip, such as geocoding a city whose coordinates it already knows.
 *
 * @param question the question
 * @param expectedCalls the calls the model must make; empty for a question that needs no tool
 * @param optionalTools the tools the model may call in addition
 */
record EvaluationCase(String question, List<ExpectedCall> expectedCalls, Set<String> optionalTools) {

    /**
     * Copies the lists.
     *
     * @param question stored as given
     * @param expectedCalls copied
     * @param optionalTools copied
     */
    EvaluationCase {
        Objects.requireNonNull(question, "question");
        expectedCalls = List.copyOf(expectedCalls);
        optionalTools = Set.copyOf(optionalTools);
    }

    /**
     * Judges how the model handled the question.
     *
     * @param result the outcome of asking the question
     * @return the verdict, with the reason for a failure
     */
    Verdict judge(AgentResult result) {
        if (result.outcome() != Outcome.ANSWERED) {
            return Verdict.fail("no final answer within the round limit");
        }
        Set<String> allowed = new HashSet<>(optionalTools);
        expectedCalls.forEach(expected -> allowed.add(expected.tool()));
        List<String> unexpected = result.toolCalls().stream().map(ToolCall::tool).filter(tool -> !allowed.contains(
                tool)).distinct().toList();
        if (!unexpected.isEmpty()) {
            return Verdict.fail("unexpected call of " + String.join(", ", unexpected));
        }
        List<String> missing = expectedCalls.stream().filter(expected -> result.toolCalls().stream().noneMatch(
                expected::matchedBy)).map(ExpectedCall::describe).toList();
        if (!missing.isEmpty()) {
            return Verdict.fail("no successful call " + String.join(", ", missing));
        }
        return Verdict.PASS;
    }

    /**
     * Describes the expected calls for the evaluation table.
     *
     * @return the description, or {@code (no tool)}
     */
    String describeExpected() {
        if (expectedCalls.isEmpty()) {
            return "(no tool)";
        }
        return expectedCalls.stream().map(ExpectedCall::describe).collect(Collectors.joining(" + "));
    }

    /**
     * A call the model must make.
     *
     * @param tool the UTCP tool name
     * @param checks the conditions on its arguments
     */
    record ExpectedCall(String tool, List<ArgumentCheck> checks) {

        /**
         * Copies the checks.
         *
         * @param tool stored as given
         * @param checks copied
         */
        ExpectedCall {
            Objects.requireNonNull(tool, "tool");
            checks = List.copyOf(checks);
        }

        /**
         * Tells whether an actual call fulfils this expectation.
         *
         * @param call the actual call
         * @return {@code true} when the call is of this tool, returned a result, and satisfies every check
         */
        boolean matchedBy(ToolCall call) {
            return call.tool().equals(tool) && call.succeeded() && checks.stream().allMatch(check -> check.test(call
                    .arguments()));
        }

        /**
         * Describes the expectation.
         *
         * @return the short tool name with the checks, such as {@code current_weather(lat~35.69, lon~139.69)}
         */
        String describe() {
            String shortName = tool.substring(tool.lastIndexOf('.') + 1);
            return shortName + checks.stream().map(ArgumentCheck::describe).collect(Collectors.joining(", ", "(",
                    ")"));
        }
    }

    /**
     * The verdict on one question.
     *
     * @param passed whether the model passed
     * @param reason why it failed; empty when it passed
     */
    record Verdict(boolean passed, String reason) {

        /** The verdict of a passed question. */
        static final Verdict PASS = new Verdict(true, "");

        /**
         * Creates the verdict of a failed question.
         *
         * @param reason why the model failed
         * @return the verdict
         */
        static Verdict fail(String reason) {
            return new Verdict(false, reason);
        }
    }
}
