package io.nncdevel.utcp.examples.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.examples.stub.BrokenHttpServer;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OllamaChatTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @Test
    void sendPostsTheModelMessagesAndToolsWithoutStreamingAndReturnsTheAssistantMessage() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.replyingWith(ScriptedOllamaServer.answer("Hi!"));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            Map<String, Object> message = chat.send(List.of(Map.of("role", "user", "content", "Hello")), List.of(Map
                    .of("type", "function")));

            assertThat(message).containsEntry("role", "assistant").containsEntry("content", "Hi!");
            assertThat(server.requests()).singleElement().isEqualTo(Map.of(
                    "model", "qwen3:14b",
                    "messages", List.of(Map.of("role", "user", "content", "Hello")),
                    "tools", List.of(Map.of("type", "function")),
                    "stream", false));
        }
    }

    @Test
    void modelReturnsTheModelGivenToTheConstructor() {
        try (OllamaChat chat = new OllamaChat(OllamaChat.DEFAULT_BASE_URL, "gpt-oss:20b", JacksonJsonCodec.create(),
                TIMEOUT)) {
            assertThat(chat.model()).isEqualTo("gpt-oss:20b");
        }
    }

    @Test
    void sendFailsWithTheStatusAndBodyWhenOllamaAnswersWithAnError() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(400,
                "{\"error\":\"registry.ollama.ai/library/llama2 does not support tools\"}");
                OllamaChat chat = new OllamaChat(server.baseUrl(), "llama2", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Ollama answered 400 for model 'llama2': "
                            + "{\"error\":\"registry.ollama.ai/library/llama2 does not support tools\"}");
        }
    }

    @Test
    void sendShortensAnErrorBodyLongerThan300Characters() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(500, "x".repeat(301));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .hasMessage("Ollama answered 500 for model 'qwen3:14b': " + "x".repeat(300) + "...");
        }
    }

    @Test
    void sendKeepsAnErrorBodyOf300Characters() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(500, "x".repeat(300));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .hasMessage("Ollama answered 500 for model 'qwen3:14b': " + "x".repeat(300));
        }
    }

    @Test
    void sendAcceptsAResponseOfExactly4MiB() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(200, chatResponseOfBytes(4_194_304));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThat(chat.send(List.of(), List.of())).containsEntry("role", "assistant");
        }
    }

    @Test
    void sendRefusesAResponseLargerThan4MiB() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(200, chatResponseOfBytes(4_194_305));
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Ollama answered with more than 4194304 bytes");
        }
    }

    @Test
    void sendFailsWhenTheResponseHasNoMessage() {
        try (ScriptedOllamaServer server = ScriptedOllamaServer.respondingRaw(200, "{\"done\":true}");
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Ollama answered without a message: {\"done\":true}");
        }
    }

    @Test
    void sendFailsWithAHintWhenOllamaIsNotRunning() {
        String baseUrl;
        try (ScriptedOllamaServer stopped = ScriptedOllamaServer.replyingWith()) {
            baseUrl = stopped.baseUrl();
        }
        try (OllamaChat chat = new OllamaChat(baseUrl, "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageContaining("is 'ollama serve' running?");
        }
    }

    @Test
    void sendFailsAndKeepsTheInterruptWhenTheThreadIsInterruptedWhileWaitingForOllama() {
        try (BrokenHttpServer server = BrokenHttpServer.neverAnswering();
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            Thread.currentThread().interrupt();

            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Interrupted while waiting for Ollama");
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void sendFailsWhenTheConnectionClosesInTheMiddleOfTheResponse() {
        try (BrokenHttpServer server = BrokenHttpServer.cuttingTheBodyShort();
                OllamaChat chat = new OllamaChat(server.baseUrl(), "qwen3:14b", JacksonJsonCodec.create(), TIMEOUT)) {
            assertThatThrownBy(() -> chat.send(List.of(), List.of()))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessage("Cannot read the response of Ollama at " + server.baseUrl() + "/api/chat");
        }
    }

    @Test
    void constructorRefusesPlainHttpToAHostThatIsNotLoopback() {
        assertThatThrownBy(() -> new OllamaChat("http://ollama.example.com:11434", "qwen3:14b", JacksonJsonCodec
                .create(), TIMEOUT)).isInstanceOf(UtcpSecurityException.class);
    }

    /** Returns a chat response whose JSON is exactly the given number of ASCII bytes long. */
    private static String chatResponseOfBytes(int length) {
        String prefix = "{\"message\":{\"role\":\"assistant\",\"content\":\"";
        String suffix = "\"}}";
        return prefix + "x".repeat(length - prefix.length() - suffix.length()) + suffix;
    }
}
