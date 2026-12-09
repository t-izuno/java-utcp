package io.nncdevel.utcp.examples.agent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The outcome of one question to a {@link ToolCallingAgent}.
 *
 * @param outcome whether the model gave a final answer
 * @param answer the final answer of the model; empty unless the outcome is {@link Outcome#ANSWERED}
 * @param toolCalls the tool calls the model asked for, in order, including those that failed
 */
public record AgentResult(Outcome outcome, String answer, List<ToolCall> toolCalls) {

    /**
     * Copies the tool calls.
     *
     * @param outcome stored as given
     * @param answer stored as given
     * @param toolCalls copied
     */
    public AgentResult {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(answer, "answer");
        toolCalls = List.copyOf(toolCalls);
    }

    /** How the conversation ended. */
    public enum Outcome {
        /** The model answered without asking for further tool calls. */
        ANSWERED,
        /** The model was still asking for tool calls when the round limit was reached. */
        ROUND_LIMIT_REACHED
    }

    /**
     * A tool call the model asked for.
     *
     * @param tool the UTCP tool name, such as {@code openweather.current_weather}
     * @param arguments the arguments the model passed
     * @param succeeded whether the tool returned a result; {@code false} when the tool was not offered or failed
     */
    public record ToolCall(String tool, Map<String, Object> arguments, boolean succeeded) {

        /**
         * Copies the arguments.
         *
         * @param tool stored as given
         * @param arguments copied
         * @param succeeded stored as given
         */
        public ToolCall {
            Objects.requireNonNull(tool, "tool");
            // Map.copyOf would reject the JSON nulls a model may send.
            arguments = Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        }
    }
}
