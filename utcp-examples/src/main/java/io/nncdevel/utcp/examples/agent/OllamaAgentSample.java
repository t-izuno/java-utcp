package io.nncdevel.utcp.examples.agent;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.environment.SampleSetup;
import io.nncdevel.utcp.examples.manual.FileManualSample;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Answers a weather question with a local LLM served by Ollama, which calls the tools of the OpenWeatherMap UTCP manual
 * ({@code openweather/openweather-manual.json}) through {@link ToolCallingAgent}.
 *
 * <p>
 * Run it in the repository root or in the {@code utcp-examples} directory, with the question as the arguments (default
 * {@value #DEFAULT_QUESTION}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.agent.OllamaAgentSample -Dexec.args="Will it rain in London tomorrow?"
 * }</pre>
 *
 * <p>
 * The environment variable {@value #MODEL_VARIABLE} selects the model (default {@value #DEFAULT_MODEL}), and
 * {@value #BASE_URL_VARIABLE} the Ollama server (default {@value OllamaChat#DEFAULT_BASE_URL}). Like the other samples,
 * the tools call the real OpenWeatherMap API with the key from {@code utcp-examples/.env}; see {@link SampleSetup}.
 * With {@value #STUB_OPTION} as the first argument, they call a local {@link OpenWeatherStubServer} instead, which
 * needs no key and knows only Tokyo, London and New York.
 */
public final class OllamaAgentSample {

    /** The model used when {@value #MODEL_VARIABLE} is not set. */
    public static final String DEFAULT_MODEL = "qwen3:14b";

    /** The environment variable that selects the model. */
    public static final String MODEL_VARIABLE = "OLLAMA_MODEL";

    /** The environment variable that holds the base URL of the Ollama server. */
    public static final String BASE_URL_VARIABLE = "OLLAMA_BASE_URL";

    /** The first argument that makes the tools call a local stub server instead of OpenWeatherMap. */
    public static final String STUB_OPTION = "--stub";

    /** The question asked when no question is given. */
    public static final String DEFAULT_QUESTION = "What is the weather in Tokyo now, and will it rain tomorrow?";

    private static final String STUB_API_KEY = "sample-stub-key";

    private OllamaAgentSample() {
    }

    /**
     * Asks the question and prints the tool calls and the answer.
     *
     * @param args {@value #STUB_OPTION} optionally, then the question
     */
    public static void main(String[] args) {
        run(List.of(args), System.getenv(), SampleSetup.rootDir(), System.out);
    }

    /**
     * Asks the question given by the arguments and prints the tool calls and the answer.
     *
     * @param args {@value #STUB_OPTION} optionally, then the words of the question; {@value #DEFAULT_QUESTION} when
     *     there are none
     * @param env the environment variables, which may set {@value #MODEL_VARIABLE} and {@value #BASE_URL_VARIABLE}
     * @param rootDir the root directory that holds the manual and the {@code .env} file
     * @param out where the outcome is printed
     */
    static void run(List<String> args, Map<String, String> env, Path rootDir, PrintStream out) {
        List<String> words = new ArrayList<>(args);
        boolean stub = !words.isEmpty() && words.get(0).equals(STUB_OPTION);
        if (stub) {
            words.remove(0);
        }
        String question = DEFAULT_QUESTION;
        if (!words.isEmpty()) {
            question = String.join(" ", words);
        }
        String model = Objects.requireNonNullElse(env.get(MODEL_VARIABLE), DEFAULT_MODEL);
        AgentResult result;
        if (stub) {
            result = askWithStub(rootDir, ollamaBaseUrl(env), model, question);
        } else {
            result = ask(rootDir, Map.of(), ollamaBaseUrl(env), model, question);
        }
        print(model, question, result, out);
    }

    /**
     * Returns the base URL of the Ollama server.
     *
     * @param env the environment variables
     * @return the value of {@value #BASE_URL_VARIABLE}, or {@value OllamaChat#DEFAULT_BASE_URL} when it is not set
     */
    static String ollamaBaseUrl(Map<String, String> env) {
        return Objects.requireNonNullElse(env.get(BASE_URL_VARIABLE), OllamaChat.DEFAULT_BASE_URL);
    }

    /**
     * Registers the manual and lets the model answer one question.
     *
     * @param rootDir the root directory that holds the manual and the {@code .env} file
     * @param variables variables that take precedence over the {@code .env} file and the environment; may be empty
     * @param ollamaBaseUrl the base URL of the Ollama server
     * @param model the model
     * @param question the question
     * @return the answer and the tool calls
     */
    static AgentResult ask(Path rootDir, Map<String, String> variables, String ollamaBaseUrl, String model,
            String question) {
        JsonCodec json = JacksonJsonCodec.create();
        try (UtcpClient client = FileManualSample.connect(rootDir, variables);
                OllamaChat chat = new OllamaChat(ollamaBaseUrl, model, json, OllamaChat.DEFAULT_TIMEOUT)) {
            return new ToolCallingAgent(client, chat, json, ToolCallingAgent.ALL_TOOLS,
                    ToolCallingAgent.DEFAULT_MAX_ROUNDS).ask(question);
        }
    }

    /**
     * Starts a stub server and lets the model answer one question with tools that call it.
     *
     * @param rootDir the root directory that holds the manual
     * @param ollamaBaseUrl the base URL of the Ollama server
     * @param model the model
     * @param question the question
     * @return the answer and the tool calls
     */
    static AgentResult askWithStub(Path rootDir, String ollamaBaseUrl, String model, String question) {
        try (OpenWeatherStubServer stub = new OpenWeatherStubServer(STUB_API_KEY)) {
            stub.start();
            return ask(rootDir, Map.of(SampleSetup.API_KEY_VARIABLE, STUB_API_KEY, SampleSetup.BASE_URL_VARIABLE,
                    stub.baseUrl()), ollamaBaseUrl, model, question);
        }
    }

    /**
     * Prints the outcome of a question.
     *
     * @param model the model
     * @param question the question
     * @param result the outcome
     * @param out where it is printed
     */
    static void print(String model, String question, AgentResult result, PrintStream out) {
        out.println("Model: " + model);
        out.println("Question: " + question);
        for (ToolCall call : result.toolCalls()) {
            String status = "";
            if (!call.succeeded()) {
                status = " (failed)";
            }
            out.println("Tool call: " + call.tool() + " " + call.arguments() + status);
        }
        if (result.outcome() == AgentResult.Outcome.ANSWERED) {
            out.println("Answer: " + result.answer());
        } else {
            out.println("No answer within " + ToolCallingAgent.DEFAULT_MAX_ROUNDS + " rounds");
        }
    }
}
