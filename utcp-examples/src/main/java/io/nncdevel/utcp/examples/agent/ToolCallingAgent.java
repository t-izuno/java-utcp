package io.nncdevel.utcp.examples.agent;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.examples.agent.AgentResult.Outcome;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.json.JsonCodec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lets an Ollama model answer a question with the tools registered in a UTCP client.
 *
 * <p>
 * For each question, the agent searches the registered tools with the question, offers them to the model as Ollama tool
 * definitions (the UTCP tool name, its description, and its {@code inputs} JSON schema as the parameters), and runs the
 * chat loop: while the model answers with {@code tool_calls}, it calls each tool through {@link UtcpClient#callTool}
 * and sends the result back as a {@code tool} message. The conversation ends when the model answers without tool calls,
 * or when the round limit is reached.
 *
 * <p>
 * Tool names are passed unchanged. UTCP names contain a dot ({@code openweather.current_weather}); Ollama 0.40 accepts
 * such names in the request and returns them unchanged in {@code tool_calls}, so no name mapping is needed.
 *
 * <p>
 * Failures the model can correct are sent back to it as the tool result instead of ending the conversation: a tool call
 * without a function name or with arguments that are not a JSON object, a tool that was not offered, and a tool call
 * that fails with a {@link UtcpException}, such as an HTTP error of the API.
 */
public final class ToolCallingAgent {

    /** The number of chat requests after which a question is given up. */
    public static final int DEFAULT_MAX_ROUNDS = 8;

    /** The value of {@code toolLimit} that offers every registered tool. */
    public static final int ALL_TOOLS = 0;

    // Says nothing about the tools: the model learns them from the manual, through the tool definitions alone.
    private static final String SYSTEM_PROMPT = "You are a helpful assistant. Call the provided tools when they help"
            + " to answer the user. Answer in the language of the user.";

    private static final Logger LOG = LoggerFactory.getLogger(ToolCallingAgent.class);

    private final UtcpClient client;
    private final OllamaChat chat;
    private final JsonCodec json;
    private final int toolLimit;
    private final int maxRounds;

    /**
     * Creates an agent.
     *
     * @param client the client whose registered tools the model may call
     * @param chat the chat client of the model
     * @param json the codec that writes tool results for the model and parses arguments sent as a JSON string
     * @param toolLimit the maximum number of tools offered per question, the best matches of a tool search with the
     *     question; {@value #ALL_TOOLS} offers every registered tool
     * @param maxRounds the maximum number of chat requests per question; at least 1
     * @throws IllegalArgumentException if {@code maxRounds} is less than 1
     */
    public ToolCallingAgent(UtcpClient client, OllamaChat chat, JsonCodec json, int toolLimit, int maxRounds) {
        if (maxRounds < 1) {
            throw new IllegalArgumentException("maxRounds must be at least 1: " + maxRounds);
        }
        this.client = Objects.requireNonNull(client, "client");
        this.chat = Objects.requireNonNull(chat, "chat");
        this.json = Objects.requireNonNull(json, "json");
        this.toolLimit = toolLimit;
        this.maxRounds = maxRounds;
    }

    /**
     * Asks the model a question and lets it call tools until it answers.
     *
     * @param question the question of the user
     * @return the answer and the tool calls
     * @throws IllegalStateException if Ollama answers with an error, for example because the model does not exist or
     *     does not support tools
     * @throws java.io.UncheckedIOException if Ollama cannot be reached
     */
    public AgentResult ask(String question) {
        List<Tool> tools = client.searchTools(question, toolLimit);
        Set<String> offered = new LinkedHashSet<>();
        List<Map<String, Object>> definitions = new ArrayList<>();
        for (Tool tool : tools) {
            offered.add(tool.name());
            definitions.add(definition(tool));
        }
        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
        messages.add(Map.of("role", "user", "content", question));
        List<ToolCall> calls = new ArrayList<>();
        for (int round = 0; round < maxRounds; round++) {
            Map<String, Object> reply = chat.send(messages, definitions);
            messages.add(reply);
            List<?> toolCalls = toolCalls(reply);
            if (toolCalls.isEmpty()) {
                return new AgentResult(Outcome.ANSWERED, Objects.toString(reply.get("content"), ""), calls);
            }
            for (Object toolCall : toolCalls) {
                messages.add(runToolCall(toolCall, offered, calls));
            }
        }
        LOG.warn("No final answer after {} rounds", maxRounds);
        return new AgentResult(Outcome.ROUND_LIMIT_REACHED, "", calls);
    }

    private static Map<String, Object> definition(Tool tool) {
        Map<String, Object> parameters = new LinkedHashMap<>(tool.inputs().toMap());
        // Ollama requires an object schema with properties even for a tool without inputs.
        parameters.putIfAbsent("type", "object");
        parameters.putIfAbsent("properties", Map.of());
        Map<String, Object> function = new LinkedHashMap<>();
        function.put("name", tool.name());
        function.put("description", tool.description());
        function.put("parameters", parameters);
        return Map.of("type", "function", "function", function);
    }

    private static List<?> toolCalls(Map<String, Object> reply) {
        if (reply.get("tool_calls") instanceof List<?> toolCalls) {
            return toolCalls;
        }
        return List.of();
    }

    private Map<String, Object> runToolCall(@Nullable Object toolCall, Set<String> offered, List<ToolCall> calls) {
        if (!(toolCall instanceof Map<?, ?> call) || !(call.get("function") instanceof Map<?, ?> function)
                || !(function.get("name") instanceof String name)) {
            LOG.warn("Malformed tool call without a function name");
            return Map.of("role", "tool", "content",
                    "Error: malformed tool call; expected function.name and function.arguments");
        }
        Map<String, Object> arguments = arguments(function.get("arguments"));
        if (arguments == null) {
            calls.add(new ToolCall(name, Map.of(), false));
            return toolMessage(name, "Error: the arguments of a tool call must be a JSON object");
        }
        if (!offered.contains(name)) {
            calls.add(new ToolCall(name, arguments, false));
            return toolMessage(name, "Error: unknown tool '" + name + "'; the available tools are " + offered);
        }
        // Argument values can hold secrets or personal data, so only their names are logged.
        LOG.info("Calling {} with arguments {}", name, arguments.keySet());
        try {
            Object result = client.callTool(name, arguments);
            calls.add(new ToolCall(name, arguments, true));
            return toolMessage(name, text(result));
        } catch (UtcpException e) {
            LOG.info("Tool {} failed: {}", name, e.getMessage());
            calls.add(new ToolCall(name, arguments, false));
            return toolMessage(name, "Error: " + e.getMessage());
        }
    }

    /** Returns the arguments as a map, or {@code null} when they are neither a JSON object nor absent. */
    private @Nullable Map<String, Object> arguments(@Nullable Object raw) {
        if (raw == null) {
            return Map.of();
        }
        if (raw instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, value) -> copy.put(String.valueOf(key), value));
            return copy;
        }
        // Ollama documents arguments as an object; some model templates still produce the OpenAI-style JSON string.
        if (raw instanceof String text) {
            try {
                return json.parseJsonObject(text);
            } catch (UtcpException e) {
                return null;
            }
        }
        return null;
    }

    private String text(@Nullable Object result) {
        if (result instanceof String text) {
            return text;
        }
        return json.writeJson(result);
    }

    private static Map<String, Object> toolMessage(String toolName, String content) {
        return Map.of("role", "tool", "tool_name", toolName, "content", content);
    }
}
