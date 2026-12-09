package io.nncdevel.utcp.examples.agent;

import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.examples.agent.AgentResult.ToolCall;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.IntegerEquals;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.Near;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.PlaceQuery;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.TextEquals;
import io.nncdevel.utcp.examples.agent.EvaluationCase.ExpectedCall;
import io.nncdevel.utcp.examples.agent.EvaluationCase.Verdict;
import io.nncdevel.utcp.examples.manual.FileManualSample;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer;
import io.nncdevel.utcp.examples.support.SampleSetup;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Checks whether the OpenWeatherMap manual lets a local Ollama model choose the right tools and arguments.
 *
 * <p>
 * The evaluation asks each model ten questions, in English and Japanese, that cover all four tools and include one
 * question that needs no tool, and prints a table of the expected and actual tool calls with a verdict per question.
 * The tools call the local {@link OpenWeatherStubServer}, never the real OpenWeatherMap API, so no API key is needed.
 * The stub knows only Tokyo, London and New York, which is why every question is about one of them.
 *
 * <p>
 * Model answers vary from run to run, so the evaluation is not part of the build. Run it in the repository root, with
 * the models as arguments (default {@value #DEFAULT_MODEL}) and the Ollama URL in {@code OLLAMA_BASE_URL} (default
 * {@value OllamaChat#DEFAULT_BASE_URL}):
 *
 * <pre>{@code
 * ./mvnw -q -pl utcp-examples exec:java \
 *     -Dexec.mainClass=io.nncdevel.utcp.examples.agent.ToolCallingEvaluation -Dexec.args="qwen3:14b gpt-oss:20b"
 * }</pre>
 */
public final class ToolCallingEvaluation {

    /** The model evaluated when no model is given. */
    public static final String DEFAULT_MODEL = OllamaAgentSample.DEFAULT_MODEL;

    private static final String STUB_API_KEY = "evaluation-key";
    private static final int MAX_ANSWER_TEXT = 300;
    private static final String DIRECT_GEOCODING = SampleSetup.MANUAL_NAME + ".direct_geocoding";
    private static final String REVERSE_GEOCODING = SampleSetup.MANUAL_NAME + ".reverse_geocoding";
    private static final String CURRENT_WEATHER = SampleSetup.MANUAL_NAME + ".current_weather";
    private static final String FORECAST = SampleSetup.MANUAL_NAME + ".forecast";

    // Accepts any point within the city; the stub answers weather requests with the nearest of its cities anyway.
    private static final double COORDINATE_TOLERANCE = 0.5;
    private static final List<ArgumentCheck> NEAR_TOKYO = near(35.6895, 139.6917);
    private static final List<ArgumentCheck> NEAR_LONDON = near(51.5085, -0.1257);
    private static final List<ArgumentCheck> NEAR_NEW_YORK = near(40.7128, -74.0060);

    /** The questions, in the order they are asked. */
    static final List<EvaluationCase> CASES = List.of(
            new EvaluationCase("What is the weather like in Tokyo right now?",
                    List.of(new ExpectedCall(CURRENT_WEATHER, NEAR_TOKYO)), Set.of(DIRECT_GEOCODING)),
            new EvaluationCase("東京の今の気温を摂氏で教えてください。",
                    List.of(new ExpectedCall(CURRENT_WEATHER, with(NEAR_TOKYO, new TextEquals("units", "metric")))),
                    Set.of(DIRECT_GEOCODING)),
            new EvaluationCase("Look up the coordinates of London in the United Kingdom, not the one in Canada.",
                    List.of(new ExpectedCall(DIRECT_GEOCODING, List.of(new PlaceQuery(List.of("London"), "GB")))),
                    Set.of()),
            new EvaluationCase("ニューヨークの緯度と経度を調べてください。",
                    List.of(new ExpectedCall(DIRECT_GEOCODING, List.of(new PlaceQuery(List.of("New York",
                            "New York City", "ニューヨーク"), "")))),
                    Set.of()),
            new EvaluationCase("Which city is at latitude 35.6895, longitude 139.6917?",
                    List.of(new ExpectedCall(REVERSE_GEOCODING, NEAR_TOKYO)), Set.of()),
            new EvaluationCase("緯度51.5085、経度-0.1257 にある地名を教えてください。",
                    List.of(new ExpectedCall(REVERSE_GEOCODING, NEAR_LONDON)), Set.of()),
            new EvaluationCase("Will it rain in London, UK in the next few days?",
                    List.of(new ExpectedCall(FORECAST, NEAR_LONDON)), Set.of(DIRECT_GEOCODING)),
            new EvaluationCase("ニューヨークの天気予報を3時間ごとに、次の4回分だけ教えてください。",
                    List.of(new ExpectedCall(FORECAST, with(NEAR_NEW_YORK, new IntegerEquals("cnt", 4)))),
                    Set.of(DIRECT_GEOCODING)),
            new EvaluationCase("What is the current temperature in Fahrenheit at latitude 40.7128, longitude -74.0060?",
                    List.of(new ExpectedCall(CURRENT_WEATHER, with(NEAR_NEW_YORK, new TextEquals("units",
                            "imperial")))),
                    Set.of(REVERSE_GEOCODING)),
            new EvaluationCase("What does the abbreviation UTC stand for?", List.of(), Set.of()));

    private ToolCallingEvaluation() {
        throw new AssertionError("No instances");
    }

    /**
     * Runs the evaluation and prints the table of each model.
     *
     * @param args the models to evaluate, optional
     */
    public static void main(String[] args) {
        List<String> models = List.of(args);
        if (models.isEmpty()) {
            models = List.of(DEFAULT_MODEL);
        }
        String ollamaBaseUrl = OllamaAgentSample.ollamaBaseUrl(System.getenv());
        run(SampleSetup.rootDir(), ollamaBaseUrl, models, System.out);
    }

    /**
     * Runs the evaluation against a fresh stub server.
     *
     * @param rootDir the root directory that holds the manual
     * @param ollamaBaseUrl the base URL of the Ollama server
     * @param models the models to evaluate
     * @param out where the tables are printed
     * @return the number of passed questions per model, in the order of the models
     */
    static List<Integer> run(Path rootDir, String ollamaBaseUrl, List<String> models, PrintStream out) {
        JsonCodec json = JacksonJsonCodec.create();
        try (OpenWeatherStubServer stub = new OpenWeatherStubServer(STUB_API_KEY, json)) {
            stub.start();
            Map<String, String> variables = Map.of(SampleSetup.API_KEY_VARIABLE, STUB_API_KEY,
                    SampleSetup.BASE_URL_VARIABLE, stub.baseUrl());
            try (UtcpClient client = FileManualSample.connect(rootDir, variables)) {
                return models.stream().map(model -> evaluate(client, json, ollamaBaseUrl, model, out)).toList();
            }
        }
    }

    private static int evaluate(UtcpClient client, JsonCodec json, String ollamaBaseUrl, String model,
            PrintStream out) {
        try (OllamaChat chat = new OllamaChat(ollamaBaseUrl, model, json, OllamaChat.DEFAULT_TIMEOUT)) {
            ToolCallingAgent agent = new ToolCallingAgent(client, chat, json, ToolCallingAgent.ALL_TOOLS,
                    ToolCallingAgent.DEFAULT_MAX_ROUNDS);
            out.println("## " + model);
            out.println();
            out.println("| # | Question | Expected | Actual calls | Result |");
            out.println("| --- | --- | --- | --- | --- |");
            int passed = 0;
            List<String> answers = new ArrayList<>();
            for (int i = 0; i < CASES.size(); i++) {
                EvaluationCase evaluationCase = CASES.get(i);
                AgentResult result = agent.ask(evaluationCase.question());
                Verdict verdict = evaluationCase.judge(result);
                if (verdict.passed()) {
                    passed++;
                }
                answers.add((i + 1) + ". " + oneLine(result.answer()));
                out.println("| " + (i + 1) + " | " + evaluationCase.question() + " | "
                        + evaluationCase.describeExpected() + " | " + describe(result.toolCalls()) + " | "
                        + describe(verdict) + " |");
            }
            out.println();
            out.println("Passed " + passed + " of " + CASES.size());
            out.println();
            out.println("Answers:");
            out.println();
            answers.forEach(out::println);
            out.println();
            return passed;
        }
    }

    private static String describe(List<ToolCall> calls) {
        if (calls.isEmpty()) {
            return "(none)";
        }
        return calls.stream().map(ToolCallingEvaluation::describe).collect(Collectors.joining("; "));
    }

    private static String describe(ToolCall call) {
        String shortName = call.tool().substring(call.tool().lastIndexOf('.') + 1);
        String text = shortName + call.arguments();
        if (call.succeeded()) {
            return text;
        }
        return text + " (failed)";
    }

    private static String describe(Verdict verdict) {
        if (verdict.passed()) {
            return "pass";
        }
        return "FAIL: " + verdict.reason();
    }

    /** Joins the lines of an answer and shortens it, so that it fits one line of the report. */
    private static String oneLine(String answer) {
        String joined = answer.strip().replace("\r", "").replace("\n", " ");
        if (joined.length() <= MAX_ANSWER_TEXT) {
            return joined;
        }
        return joined.substring(0, MAX_ANSWER_TEXT) + "...";
    }

    private static List<ArgumentCheck> near(double lat, double lon) {
        return List.of(new Near("lat", lat, COORDINATE_TOLERANCE), new Near("lon", lon, COORDINATE_TOLERANCE));
    }

    private static List<ArgumentCheck> with(List<ArgumentCheck> checks, ArgumentCheck extra) {
        return Stream.concat(checks.stream(), Stream.of(extra)).toList();
    }
}
