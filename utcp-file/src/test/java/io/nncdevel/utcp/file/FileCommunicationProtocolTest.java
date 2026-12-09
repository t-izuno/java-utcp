package io.nncdevel.utcp.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class FileCommunicationProtocolTest {

    private static final String JSON_MANUAL = """
            {"manual_version": "2.0.0", "tools": [
              {"name": "readme", "description": "Returns the readme",
               "tool_call_template": {"call_template_type": "file", "file_path": "data/readme.txt"}}]}
            """;

    private static final String YAML_MANUAL = """
            manual_version: 3.0.0
            tools:
              - name: readme
                tool_call_template: {call_template_type: file, file_path: data/readme.txt}
            """;

    private static final String OPENAPI = """
            swagger: "2.0"
            info: {title: Weather, version: 4.5.6}
            host: api.example.com
            schemes: [https]
            securityDefinitions:
              key: {type: apiKey, in: query, name: appid}
            security: [{key: []}]
            paths:
              /weather:
                get: {operationId: current}
            """;

    private final UtcpRegistry registry = TestHttpCallTemplate.registry();
    private final FileCommunicationProtocol protocol = new FileCommunicationProtocol(registry);
    private UtcpClient client;

    @TempDir
    private Path tempDir;
    private Path rootDir;
    private Path outsideDir;

    @BeforeEach
    void createFiles() throws IOException {
        rootDir = Files.createDirectory(tempDir.resolve("root"));
        outsideDir = Files.createDirectory(tempDir.resolve("outside"));
        Files.createDirectories(rootDir.resolve("data"));
        write("manual.json", JSON_MANUAL);
        write("data/readme.txt", "Hello, file");
        client = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), registry);
    }

    @AfterEach
    void closeClient() {
        client.close();
    }

    private Path write(String relativePath, String text) throws IOException {
        return Files.writeString(rootDir.resolve(relativePath), text, StandardCharsets.UTF_8);
    }

    /** Creates a named pipe in the root directory; nothing ever writes to it, so opening it would block. */
    private void namedPipe(String name) throws IOException, InterruptedException {
        Process mkfifo = new ProcessBuilder("mkfifo", rootDir.resolve(name).toString()).inheritIO().start();
        assertThat(mkfifo.waitFor()).isZero();
    }

    private RegisterManualResult register(String filePath) {
        return protocol.registerManual(client, new FileCallTemplate("manual", filePath));
    }

    private static String error(RegisterManualResult result) {
        assertThat(result.success()).isFalse();
        assertThat(result.manual().tools()).isEmpty();
        assertThat(result.errors()).hasSize(1);
        return result.errors().get(0);
    }

    @Nested
    class RegisterManual {

        @Test
        void readsAJsonManualRelativeToTheRoot() {
            RegisterManualResult result = register("manual.json");

            assertThat(result.success()).isTrue();
            assertThat(result.manual().manualVersion()).isEqualTo("2.0.0");
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("readme");
        }

        @Test
        void readsAYamlManualWithTheExtensionYml() throws IOException {
            write("manual.yml", YAML_MANUAL);

            assertThat(register("manual.yml").manual().manualVersion()).isEqualTo("3.0.0");
        }

        @Test
        void readsAYamlManualWithTheExtensionYamlInUpperCase() throws IOException {
            write("MANUAL2.YAML", YAML_MANUAL);

            assertThat(register("MANUAL2.YAML").manual().manualVersion()).isEqualTo("3.0.0");
        }

        @Test
        void acceptsAnAbsolutePathInsideTheRoot() {
            assertThat(register(rootDir.resolve("manual.json").toString()).success()).isTrue();
        }

        @Test
        void acceptsDotDotThatStaysInsideTheRoot() {
            assertThat(register("data/../manual.json").success()).isTrue();
        }

        @Test
        void convertsAnOpenApiDocument() throws IOException {
            write("openapi.yaml", OPENAPI);

            RegisterManualResult result = register("openapi.yaml");

            assertThat(result.success()).isTrue();
            assertThat(result.manual().manualVersion()).isEqualTo("4.5.6");
            assertThat(result.manual().tools().get(0).toolCallTemplate()).isInstanceOfSatisfying(
                    TestHttpCallTemplate.class, http -> {
                        assertThat(http.name()).isEqualTo("manual");
                        assertThat(http.url()).isEqualTo("https://api.example.com/weather");
                    });
        }

        @Test
        void appliesAuthToolsToGeneratedTools() throws IOException {
            write("openapi.yaml", OPENAPI);
            Auth auth = new ApiKeyAuth("secret", "appid", ApiKeyAuth.Location.QUERY);

            RegisterManualResult result = protocol.registerManual(client, new FileCallTemplate("manual",
                    "openapi.yaml", auth, null));

            assertThat(result.manual().tools().get(0).toolCallTemplate().auth()).isEqualTo(auth);
        }

        @Test
        void refusesDotDotLeavingTheRoot() throws IOException {
            Files.writeString(outsideDir.resolve("secret.json"), JSON_MANUAL);

            assertThat(error(register("../outside/secret.json"))).contains("outside the root directory");
        }

        @Test
        void refusesAnAbsolutePathOutsideTheRoot() throws IOException {
            Path secret = Files.writeString(outsideDir.resolve("secret.json"), JSON_MANUAL);

            assertThat(error(register(secret.toString()))).contains("outside the root directory");
        }

        // Path.startsWith compares whole names; a string prefix check would let root-evil pass as inside root.
        @Test
        void refusesASiblingDirectoryWhoseNameStartsWithTheRootName() throws IOException {
            Path evil = Files.createDirectory(tempDir.resolve("root-evil"));
            Files.writeString(evil.resolve("secret.json"), JSON_MANUAL);

            assertThat(error(register("../root-evil/secret.json"))).contains("outside the root directory");
        }

        @Test
        void refusesAnAbsolutePathIntoASiblingDirectoryWhoseNameStartsWithTheRootName() throws IOException {
            Path evil = Files.createDirectory(tempDir.resolve("root-evil"));
            Path secret = Files.writeString(evil.resolve("secret.json"), JSON_MANUAL);

            assertThat(error(register(secret.toString()))).contains("outside the root directory");
        }

        @Test
        void refusesASymbolicLinkToAFileOutsideTheRoot() throws IOException {
            Path secret = Files.writeString(outsideDir.resolve("secret.json"), JSON_MANUAL);
            Files.createSymbolicLink(rootDir.resolve("link.json"), secret);

            assertThat(error(register("link.json"))).contains("outside the root directory");
        }

        @Test
        void refusesAFileUnderASymbolicLinkToADirectoryOutsideTheRoot() throws IOException {
            Files.writeString(outsideDir.resolve("secret.json"), JSON_MANUAL);
            Files.createSymbolicLink(rootDir.resolve("linked-dir"), outsideDir);

            assertThat(error(register("linked-dir/secret.json"))).contains("outside the root directory");
        }

        @Test
        void followsASymbolicLinkThatStaysInsideTheRoot() throws IOException {
            Files.createSymbolicLink(rootDir.resolve("alias.json"), rootDir.resolve("manual.json"));

            assertThat(register("alias.json").manual().manualVersion()).isEqualTo("2.0.0");
        }

        @Test
        @DisabledOnOs(OS.WINDOWS)
        void reportsANamedPipeWithoutOpeningIt() throws Exception {
            namedPipe("pipe.json");

            assertThat(error(register("pipe.json"))).contains("not a regular file");
        }

        @Test
        void reportsAMissingFile() {
            assertThat(error(register("missing.json"))).contains("does not exist");
        }

        @Test
        void reportsASymbolicLinkLoopAsUnresolvable() throws IOException {
            Files.createSymbolicLink(rootDir.resolve("loop.json"), rootDir.resolve("loop.json"));

            assertThat(error(register("loop.json"))).contains("The file 'loop.json' cannot be resolved: ");
        }

        @Test
        @DisabledOnOs(OS.WINDOWS)
        void reportsAFileWithoutReadPermissionAsUnreadable() throws IOException {
            Files.setPosixFilePermissions(rootDir.resolve("manual.json"), Set.of());

            assertThat(error(register("manual.json"))).contains("The file 'manual.json' cannot be read: ");
        }

        @Test
        void reportsADirectory() throws IOException {
            Files.createDirectory(rootDir.resolve("dir.json"));

            assertThat(error(register("dir.json"))).contains("not a regular file");
        }

        @Test
        void reportsAnUnsupportedExtension() {
            assertThat(error(register("data/readme.txt"))).contains(".json, .yaml or .yml");
        }

        @Test
        void reportsAnUnsupportedExtensionBeforeReadingTheFile() {
            FileCommunicationProtocol small = new FileCommunicationProtocol(registry, 1);

            String error = error(small.registerManual(client, new FileCallTemplate("manual", "data/readme.txt")));

            assertThat(error).contains(".json, .yaml or .yml").doesNotContain("larger than");
        }

        @Test
        void reportsInvalidJson() throws IOException {
            write("broken.json", "{\"tools\": [");

            assertThat(error(register("broken.json")))
                    .startsWith("Cannot read the file manual 'manual': Invalid JSON: ");
        }

        @Test
        void reportsAnInvalidManual() throws IOException {
            write("invalid.json", "{\"manual_version\": \"1\"}");

            assertThat(error(register("invalid.json"))).contains("tools is required");
        }

        @Test
        void reportsAFileLargerThanTheLimit() {
            FileCommunicationProtocol small = new FileCommunicationProtocol(registry, 10);

            String error = error(small.registerManual(client, new FileCallTemplate("manual", "manual.json")));

            assertThat(error).contains("larger than 10 bytes");
        }

        @Test
        void acceptsAFileOfExactlyTheLimit() throws IOException {
            String manual = "{\"tools\": []}";
            write("exact.json", manual);
            FileCommunicationProtocol exact = new FileCommunicationProtocol(registry, manual.length());

            assertThat(exact.registerManual(client, new FileCallTemplate("manual", "exact.json")).success())
                    .isTrue();
        }

        @Test
        void reportsInvalidUtf8() throws IOException {
            Files.write(rootDir.resolve("latin1.json"), new byte[]{'{', '"', (byte) 0xE9, '"', ':', '1', '}'});

            assertThat(error(register("latin1.json"))).contains("not valid UTF-8");
        }

        @Test
        void reportsAnInvalidPath() {
            assertThat(error(register("bad\0name.json"))).contains("Invalid file path");
        }

        @Test
        void reportsAMissingRootDirectory() {
            try (UtcpClient orphan = Utcp.createClient(tempDir.resolve("gone"), UtcpClientConfig.defaults(),
                    registry)) {
                String error = error(protocol.registerManual(orphan, new FileCallTemplate("manual",
                        "manual.json")));

                assertThat(error).contains("root directory does not exist");
            }
        }

        @Test
        void rejectsOtherCallTemplates() {
            CallTemplate other = new TestHttpCallTemplate("m", null, null, "GET", "https://example.com");

            assertThatThrownBy(() -> protocol.registerManual(client, other)).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("FileCallTemplate");
        }

        @Test
        void rejectsASizeLimitOfZero() {
            assertThatThrownBy(() -> new FileCommunicationProtocol(registry, 0)).isInstanceOf(
                    IllegalArgumentException.class);
        }

        @Test
        void rejectsASizeLimitOfIntegerMaxValue() {
            assertThatThrownBy(() -> new FileCommunicationProtocol(registry, Integer.MAX_VALUE)).isInstanceOf(
                    IllegalArgumentException.class);
        }
    }

    @Nested
    class CallTool {

        @Test
        void returnsTheFileText() {
            assertThat(protocol.callTool(client, "m.readme", Map.of(), new FileCallTemplate("t",
                    "data/readme.txt"))).isEqualTo("Hello, file");
        }

        @Test
        void streamsTheFileTextAsOneElement() {
            try (ToolStream stream = protocol.callToolStreaming(client, "m.readme", Map.of(), new FileCallTemplate(
                    "t", "data/readme.txt"))) {
                assertThat(stream).toIterable().containsExactly("Hello, file");
            }
        }

        @Test
        void refusesAFileOutsideTheRoot() throws IOException {
            Files.writeString(outsideDir.resolve("secret.txt"), "secret");

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    "../outside/secret.txt"))).isInstanceOf(UtcpSecurityException.class);
        }

        @Test
        void refusesASymbolicLinkToAFileOutsideTheRoot() throws IOException {
            Path secret = Files.writeString(outsideDir.resolve("secret.txt"), "secret");
            Files.createSymbolicLink(rootDir.resolve("link.txt"), secret);

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    "link.txt"))).isInstanceOf(UtcpSecurityException.class).hasMessageContaining(
                            "outside the root directory");
        }

        @Test
        void refusesAnAbsolutePathOutsideTheRoot() throws IOException {
            Path secret = Files.writeString(outsideDir.resolve("secret.txt"), "secret");

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    secret.toString()))).isInstanceOf(UtcpSecurityException.class).hasMessageContaining(
                            "outside the root directory");
        }

        @Test
        @DisabledOnOs(OS.WINDOWS)
        void reportsANamedPipeWithoutOpeningIt() throws Exception {
            namedPipe("pipe.txt");

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    "pipe.txt"))).isInstanceOf(UtcpException.class).hasMessageContaining("not a regular file");
        }

        @Test
        void returnsAFileOfAnyExtension() {
            assertThat(protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t", "manual.json")))
                    .isEqualTo(JSON_MANUAL);
        }

        @Test
        void reportsAFileLargerThanTheLimit() {
            FileCommunicationProtocol small = new FileCommunicationProtocol(registry, 10);

            assertThatThrownBy(() -> small.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    "data/readme.txt"))).isInstanceOf(UtcpException.class).hasMessage(
                            "The file 'data/readme.txt' is larger than 10 bytes");
        }

        @Test
        void reportsAMissingFile() {
            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), new FileCallTemplate("t",
                    "missing.txt"))).isInstanceOf(UtcpException.class).hasMessageContaining("does not exist");
        }

        @Test
        void rejectsOtherCallTemplates() {
            CallTemplate other = new TestHttpCallTemplate("m", null, null, "GET", "https://example.com");

            assertThatThrownBy(() -> protocol.callTool(client, "m.t", Map.of(), other)).isInstanceOf(
                    IllegalArgumentException.class);
        }

        @Test
        void deregisterDoesNothing() {
            protocol.deregisterManual(client, new FileCallTemplate("t", "manual.json"));

            assertThat(register("manual.json").success()).isTrue();
        }
    }

    @Nested
    class ThroughTheClient {

        @Test
        void registersAndCallsFileTools() {
            RegisterManualResult result = client.registerManual(new FileCallTemplate("docs", "manual.json"));

            assertThat(result.success()).isTrue();
            assertThat(client.callTool("docs.readme", Map.of())).isEqualTo("Hello, file");
            assertThat(client.deregisterManual("docs")).isTrue();
        }

        @Test
        void substitutesVariablesInTheFilePath() {
            try (UtcpClient withVariables = Utcp.createClient(rootDir, UtcpClientConfig.builder().variables(Map.of(
                    "docs_MANUAL", "manual.json")).build(), registry)) {
                RegisterManualResult result = withVariables.registerManual(new FileCallTemplate("docs",
                        "${MANUAL}"));

                assertThat(result.success()).isTrue();
            }
        }

        @Test
        void keepsOpenApiToolsOnlyWhenHttpIsAllowed() throws IOException {
            write("openapi.yaml", OPENAPI);

            assertThat(client.registerManual(new FileCallTemplate("w1", "openapi.yaml")).manual().tools())
                    .isEmpty();
            assertThat(client.registerManual(new FileCallTemplate("w2", "openapi.yaml", null, List.of("http")))
                    .manual().tools()).extracting(Tool::name).containsExactly("w2.current");
        }

        @Test
        void isFoundByTheServiceLoader() {
            UtcpRegistry loaded = UtcpRegistry.fromServiceLoader(FilePlugin.class.getClassLoader());

            assertThat(loaded.callTemplateTypes()).contains("file");
            assertThat(loaded.communicationProtocol("file")).get().isInstanceOf(FileCommunicationProtocol.class);
        }
    }
}
