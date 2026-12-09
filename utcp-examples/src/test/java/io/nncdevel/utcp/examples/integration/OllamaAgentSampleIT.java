package io.nncdevel.utcp.examples.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.agent.OllamaAgentSample;
import io.nncdevel.utcp.examples.agent.ScriptedOllamaServer;
import io.nncdevel.utcp.examples.environment.JavaCommandLine;
import io.nncdevel.utcp.examples.environment.SampleFixture;
import io.nncdevel.utcp.examples.stub.OpenWeatherStubServer.RecordedRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the agent sample as a user does, through its {@code main} method in a child process started in the root
 * directory, against a scripted Ollama server on loopback. The tools call either the stub the sample starts itself
 * ({@code --stub}) or the stub of the fixture, which the {@code .env} file of the root directory names.
 */
class OllamaAgentSampleIT {

    private static final long PROCESS_TIMEOUT_SECONDS = 60;

    @TempDir
    Path tempDir;

    private SampleFixture fixture;

    @BeforeEach
    void start() {
        fixture = SampleFixture.start(tempDir.resolve("root"));
    }

    @AfterEach
    void stop() {
        fixture.close();
    }

    @Test
    void stubOptionAnswersWithToolsThatCallTheStubTheSampleStarts() throws IOException, InterruptedException {
        try (ScriptedOllamaServer ollama = ScriptedOllamaServer.replyingWith(ScriptedOllamaServer.toolCall(
                "openweather.direct_geocoding", "{\"q\":\"London,GB\"}"),
                ScriptedOllamaServer.answer(
                        "London is in England."))) {
            String printed = runSample(ollama, Map.of(OllamaAgentSample.MODEL_VARIABLE, "gpt-oss:20b"),
                    OllamaAgentSample.STUB_OPTION, "Where", "is",
                    "London?");

            assertThat(printed).isEqualTo("""
                    Model: gpt-oss:20b
                    Question: Where is London?
                    Tool call: openweather.direct_geocoding {q=London,GB}
                    Answer: London is in England.
                    """);
            assertThat(ollama.requests()).extracting(request -> request.get("model")).containsExactly("gpt-oss:20b",
                    "gpt-oss:20b");
            assertThat(ollama.lastMessage()).containsEntry("role", "tool").containsEntry("tool_name",
                    "openweather.direct_geocoding");
            assertThat(String.valueOf(ollama.lastMessage().get("content"))).contains("London").contains("51.5085");
        }
        assertThat(fixture.stub().requests()).isEmpty();
    }

    @Test
    void withoutArgumentsAsksTheDefaultQuestionWithTheVariablesOfTheEnvFile() throws IOException,
            InterruptedException {
        try (ScriptedOllamaServer ollama = ScriptedOllamaServer.replyingWith(ScriptedOllamaServer.toolCall(
                "openweather.direct_geocoding", "{\"q\":\"Tokyo\"}"))) {
            String printed = runSample(ollama, Map.of());

            assertThat(printed).isEqualTo("""
                    Model: %s
                    Question: %s
                    Tool call: openweather.direct_geocoding {q=Tokyo}
                    Answer: Done.
                    """.formatted(OllamaAgentSample.DEFAULT_MODEL, OllamaAgentSample.DEFAULT_QUESTION));
            assertThat(ollama.requests()).extracting(request -> request.get("model")).containsOnly(
                    OllamaAgentSample.DEFAULT_MODEL);
        }
        assertThat(fixture.stub().requests()).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("/geo/1.0/direct");
            assertThat(request.parameter("q")).hasValue("Tokyo");
            assertThat(request.parameter("appid")).hasValue(SampleFixture.API_KEY);
        });
        assertThat(fixture.stub().requests()).extracting(RecordedRequest::path).containsExactly("/geo/1.0/direct");
    }

    /**
     * Runs the sample with extra environment variables and returns what it printed. The child gets no inherited Ollama
     * or OpenWeatherMap variables, so neither a real Ollama nor the real API is ever called.
     */
    private String runSample(ScriptedOllamaServer ollama, Map<String, String> variables, String... args)
            throws IOException,
            InterruptedException {
        List<String> command = new ArrayList<>(List.of(JavaCommandLine.javaExecutable(), "-cp", JavaCommandLine
                .classPath(), OllamaAgentSample.class.getName()));
        command.addAll(List.of(args));
        Path output = tempDir.resolve("output.txt");
        Path errors = tempDir.resolve("errors.txt");
        ProcessBuilder builder = new ProcessBuilder(command).directory(fixture.rootDir().toFile())
                .redirectOutput(output.toFile()).redirectError(errors.toFile());
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(name -> name.startsWith("OLLAMA_") || name.startsWith("openweather_"));
        env.put(OllamaAgentSample.BASE_URL_VARIABLE, ollama.baseUrl());
        env.putAll(variables);
        Process process = builder.start();
        if (!process.waitFor(PROCESS_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("The sample did not end in time");
        }
        assertThat(process.exitValue()).as(() -> readQuietly(errors)).isZero();
        return Files.readString(output, StandardCharsets.UTF_8).replace(System.lineSeparator(), "\n");
    }

    private static String readQuietly(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(cannot read " + file + ": " + e.getMessage() + ")";
        }
    }
}
