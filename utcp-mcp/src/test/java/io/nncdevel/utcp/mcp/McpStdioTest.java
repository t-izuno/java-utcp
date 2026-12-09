package io.nncdevel.utcp.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.nncdevel.utcp.Utcp;
import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.client.UtcpClient;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Registers and calls the tools of an SDK-based MCP server started as a child process over stdio. */
class McpStdioTest {

    private static final UtcpRegistry REGISTRY = UtcpRegistry.fromServiceLoader(McpStdioTest.class.getClassLoader());

    /** A registry whose protocol gives up after a short time, for the tests in which a server never answers. */
    private static final UtcpRegistry SHORT_TIMEOUT = registryWithTimeout(Duration.ofSeconds(3));

    private static final Set<String> SDK_INHERITED_VARIABLES = Set.of("HOME", "LOGNAME", "PATH", "SHELL", "TERM",
            "USER");

    @TempDir
    static Path rootDir;

    private static UtcpClient client;

    private static RegisterManualResult registered;

    @BeforeAll
    static void registerManual() throws IOException {
        Files.createDirectories(rootDir.resolve("work"));
        client = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY);
        registered = client.registerManual(REGISTRY.callTemplateFromMap(manual("local", "test", true, Map.of("cwd",
                "work", "env", Map.of("CONFIGURED", "yes")))));
    }

    @AfterAll
    static void closeClient() {
        client.close();
    }

    @Test
    void registerManual_listsServerToolsPrefixedWithServerAndManual() {
        assertThat(registered.success()).as(String.valueOf(registered.errors())).isTrue();
        assertThat(registered.manual().tools()).extracting(Tool::name)
                .contains("local.test.echo", "local.test.add", "local.test.fail");
        Tool add = registered.manual().tools().stream().filter(t -> t.name().equals("local.test.add")).findFirst()
                .orElseThrow();
        assertThat(add.description()).isEqualTo("Adds two numbers");
        assertThat(add.outputs().properties()).containsKey("sum");
        assertThat(add.toolCallTemplate()).isInstanceOf(McpCallTemplate.class);
    }

    @Test
    void registerManual_withResources_registersResourceToolsExceptOnesShadowedByATool() {
        assertThat(registered.manual().tools()).extracting(Tool::name)
                .contains("local.test.resource_config")
                .containsOnlyOnce("local.test.resource_shadowed");
        Tool config = registered.manual().tools().stream()
                .filter(t -> t.name().equals("local.test.resource_config"))
                .findFirst()
                .orElseThrow();
        assertThat(config.description()).isEqualTo("Read resource: The configuration. URI: file:///config.txt");
    }

    @Test
    void callTool_textContent_returnsTheText() {
        assertThat(client.callTool("local.test.echo", Map.of("message", "hello"))).isEqualTo("hello");
    }

    @Test
    void callTool_structuredContent_returnsTheStructuredValue() {
        assertThat(client.callTool("local.test.add", Map.of("a", 2, "b", 3))).isEqualTo(Map.of("sum", 5));
    }

    @Test
    void callTool_jsonText_returnsTheParsedJson() {
        assertThat(client.callTool("local.test.json_text", Map.of())).isEqualTo(Map.of("a", List.of(1, 2)));
    }

    @Test
    void callTool_numberText_returnsTheNumber() {
        assertThat(client.callTool("local.test.number_text", Map.of())).isEqualTo(42);
    }

    @Test
    void callTool_severalItems_returnsAListOfConvertedItems() {
        assertThat(client.callTool("local.test.multi", Map.of())).isEqualTo(List.of("first", 7));
    }

    @Test
    void callTool_imageContent_returnsTheMcpJsonForm() {
        assertThat(client.callTool("local.test.image", Map.of()))
                .isEqualTo(Map.of("type", "image", "data", "aGVsbG8=", "mimeType", "image/png"));
    }

    @Test
    void callTool_noContent_returnsAnEmptyList() {
        assertThat(client.callTool("local.test.empty", Map.of())).isEqualTo(List.of());
    }

    @Test
    void callTool_errorResult_throwsWithTheErrorText() {
        assertThatThrownBy(() -> client.callTool("local.test.fail", Map.of()))
                .isInstanceOf(UtcpException.class)
                .hasMessageContaining("local.test.fail")
                .hasMessageContaining("boom");
    }

    @Test
    void callTool_resourceTool_readsTheResource() {
        assertThat(client.callTool("local.test.resource_config", Map.of())).isEqualTo(Map.of("contents", List.of(Map
                .of("uri", "file:///config.txt", "mimeType", "text/plain", "text", "debug=true"))));
    }

    @Test
    void callTool_resourceNameShadowedByATool_callsTheTool() {
        assertThat(client.callTool("local.test.resource_shadowed", Map.of())).isEqualTo("tool wins");
    }

    @Test
    void callToolStreaming_yieldsTheSingleResult() {
        List<Object> values = new ArrayList<>();
        try (ToolStream stream = client.callToolStreaming("local.test.echo", Map.of("message", "once"))) {
            stream.forEachRemaining(values::add);
        }
        assertThat(values).containsExactly("once");
    }

    @Test
    void callTool_process_runsInTheResolvedWorkingDirectoryWithTheConfiguredEnvironment() throws IOException {
        Map<?, ?> process = (Map<?, ?>) client.callTool("local.test.process", Map.of());
        assertThat(Path.of((String) process.get("cwd")).toRealPath()).isEqualTo(rootDir.resolve("work").toRealPath());
        assertThat(process.get("configured")).isEqualTo("yes");
    }

    @Test
    void callTool_process_doesNotInheritTheHostEnvironment() {
        Optional<String> hostOnly = System.getenv().keySet().stream()
                .filter(name -> !SDK_INHERITED_VARIABLES.contains(name))
                .findFirst();
        assumeTrue(hostOnly.isPresent(), "the test JVM has only variables the SDK passes on");
        Map<?, ?> process = (Map<?, ?>) client.callTool("local.test.process", Map.of());
        assertThat(String.valueOf(process.get("envNames"))).doesNotContain(hostOnly.get());
    }

    @Test
    void callTool_afterTheServerProcessDied_failsOnceAndThenUsesANewSession() throws Exception {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), SHORT_TIMEOUT)) {
            own.registerManual(SHORT_TIMEOUT.callTemplateFromMap(manual("crashing", "test", false, Map.of())));
            long firstPid = pid(own, "crashing");

            assertThatThrownBy(() -> own.callTool("crashing.test.crash", Map.of())).isInstanceOf(UtcpException.class);

            assertThat(own.callTool("crashing.test.echo", Map.of("message", "back"))).isEqualTo("back");
            assertThat(pid(own, "crashing")).isNotEqualTo(firstPid);
        }
    }

    @Test
    void close_stopsTheServerProcess() throws Exception {
        UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY);
        own.registerManual(REGISTRY.callTemplateFromMap(manual("closing", "test", false, Map.of())));
        ProcessHandle server = ProcessHandle.of(pid(own, "closing")).orElseThrow();

        own.close();

        server.onExit().get(Duration.ofSeconds(10).toMillis(), TimeUnit.MILLISECONDS);
        assertThat(server.isAlive()).isFalse();
    }

    @Test
    void callTool_concurrentFirstCallsWithANewConfiguration_shareOneSession() throws Exception {
        McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY
                .jsonCodec());
        protocol.registerManual(client, template(manual("parallel", "test", false, Map.of())));
        McpCallTemplate reconfigured = template(manual("parallel", "test", false, Map.of("env", Map.of("CONFIGURED",
                "changed"))));
        try {
            assertThat(processIdsOfConcurrentCalls(protocol, reconfigured, 6)).hasSize(1);
        } finally {
            protocol.close();
        }
    }

    @Test
    void callTool_changedServerConfiguration_closesTheOldSessionAndOpensOneWithTheNewConfiguration()
            throws Exception {
        McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY
                .jsonCodec());
        McpCallTemplate original = template(manual("reconf", "test", false, Map.of("env", Map.of("CONFIGURED",
                "before"))));
        protocol.registerManual(client, original);
        try {
            Map<?, ?> before = process(protocol, original);
            Map<?, ?> after = process(protocol, template(manual("reconf", "test", false, Map.of("env", Map.of(
                    "CONFIGURED", "after")))));

            assertThat(after.get("configured")).isEqualTo("after");
            assertThat(after.get("pid")).isNotEqualTo(before.get("pid"));
            assertThat(exitsSoon(((Number) before.get("pid")).longValue())).isTrue();
        } finally {
            protocol.close();
        }
    }

    @Test
    void callTool_resourceAfterTheServerWasKilled_isRetriedOnceOnANewSession() throws Exception {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), SHORT_TIMEOUT)) {
            own.registerManual(SHORT_TIMEOUT.callTemplateFromMap(manual("killed", "test", true, Map.of())));
            long firstPid = pid(own, "killed");
            killAndAwaitExit(firstPid);

            assertThat(own.callTool("killed.test.resource_config", Map.of())).isEqualTo(Map.of("contents", List.of(
                    Map.of("uri", "file:///config.txt", "mimeType", "text/plain", "text", "debug=true"))));
            assertThat(pid(own, "killed")).isNotEqualTo(firstPid);
        }
    }

    @Test
    void callTool_resourceThatKillsEveryServer_failsAfterOneRetryWithTheFirstFailureSuppressed() {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), SHORT_TIMEOUT)) {
            own.registerManual(SHORT_TIMEOUT.callTemplateFromMap(manual("crashy", "test", true, Map.of())));

            assertThatThrownBy(() -> own.callTool("crashy.test.resource_crash", Map.of()))
                    .isInstanceOf(UtcpException.class)
                    .hasMessage("The session of MCP server 'test' failed again after it was reopened")
                    .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
        }
    }

    @Test
    void deregisterManual_leavesTheSessionsOfOtherManualsOpen() {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY)) {
            own.registerManual(REGISTRY.callTemplateFromMap(manual("staying", "test", false, Map.of())));
            own.registerManual(REGISTRY.callTemplateFromMap(manual("going", "test", false, Map.of())));
            long stayingPid = pid(own, "staying");

            own.deregisterManual("going");

            assertThat(pid(own, "staying")).isEqualTo(stayingPid);
        }
    }

    @Test
    void protocolClose_refusesLaterCalls() {
        McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY
                .jsonCodec());
        McpCallTemplate template = (McpCallTemplate) REGISTRY.callTemplateFromMap(manual("local", "test", false, Map
                .of()));
        protocol.registerManual(client, template);

        protocol.close();

        assertThatThrownBy(() -> protocol.callTool(client, "local.test.echo", Map.of("message", "x"), template))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void deregisterManual_stopsTheServerProcess() throws Exception {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY)) {
            own.registerManual(REGISTRY.callTemplateFromMap(manual("leaving", "test", false, Map.of())));
            ProcessHandle server = ProcessHandle.of(pid(own, "leaving")).orElseThrow();

            assertThat(own.deregisterManual("leaving")).isTrue();

            server.onExit().get(Duration.ofSeconds(10).toMillis(), TimeUnit.MILLISECONDS);
            assertThat(server.isAlive()).isFalse();
        }
    }

    @Test
    void registerManual_serverThatCannotStart_failsTheWholeManual() {
        Map<String, Object> manual = manual("broken", "good", false, Map.of());
        Map<Object, Object> servers = new LinkedHashMap<>(serversOf(manual));
        servers.put("bad", Map.of("command", rootDir.resolve("missing-executable").toString()));
        manual.put("config", Map.of("mcpServers", servers));
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), SHORT_TIMEOUT)) {
            RegisterManualResult result = own.registerManual(SHORT_TIMEOUT.callTemplateFromMap(manual));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().startsWith("MCP server 'bad'");
            assertThat(own.searchTools("echo", 10, null)).isEmpty();
        }
    }

    @Test
    void callTool_nameNotRegisteredByTheProtocol_isRejected() {
        McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY
                .jsonCodec());
        McpCallTemplate template = (McpCallTemplate) REGISTRY.callTemplateFromMap(manual("local", "test", false, Map
                .of()));
        assertThatThrownBy(() -> protocol.callTool(client, "local.test.echo", Map.of(), template))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Tool 'local.test.echo' is not a registered tool of manual 'local'");
        protocol.close();
    }

    @Test
    void callTool_afterDeregistration_isRejected() {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY);
                McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(),
                        REGISTRY.jsonCodec())) {
            McpCallTemplate template = template(manual("gone", "test", false, Map.of()));
            protocol.registerManual(own, template);

            protocol.deregisterManual(own, template);

            assertThatThrownBy(() -> protocol.callTool(own, "gone.test.echo", Map.of("message", "x"), template))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Tool 'gone.test.echo' is not a registered tool of manual 'gone'");
        }
    }

    @Test
    void callTool_serverRemovedFromTheTemplateAfterRegistration_isRejected() {
        try (McpCommunicationProtocol protocol = new McpCommunicationProtocol(REGISTRY.httpClientFactory(), REGISTRY
                .jsonCodec())) {
            protocol.registerManual(client, template(manual("moved", "test", false, Map.of())));
            McpCallTemplate renamedServer = template(manual("moved", "renamed", false, Map.of()));

            assertThatThrownBy(() -> protocol.callTool(client, "moved.test.echo", Map.of("message", "x"),
                    renamedServer))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Tool 'moved.test.echo' belongs to MCP server 'test', which manual 'moved' no longer"
                            + " configures");
        }
    }

    @Test
    void callTool_toolWhoseNameStartsWithAnotherServerName_callsTheServerThatListedIt() {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY)) {
            RegisterManualResult result = own.registerManual(REGISTRY.callTemplateFromMap(manualWithServers("prefix",
                    Map.of("a", serverEntry(DottedToolTestServer.class, "server a"), "a.b", serverEntry(
                            StdioTestServer.class, "server a.b")))));
            assertThat(result.success()).as(String.valueOf(result.errors())).isTrue();

            assertThat(own.callTool("prefix.a.b.identify", Map.of())).isEqualTo("server a");
        }
    }

    @Test
    void registerManual_twoServersExposingTheSameToolName_failsNamingBothTools() {
        try (UtcpClient own = Utcp.createClient(rootDir, UtcpClientConfig.defaults(), REGISTRY)) {
            Map<String, Object> servers = new LinkedHashMap<>();
            servers.put("a", serverEntry(DottedToolTestServer.class, "server a"));
            servers.put("a.b", serverEntry(DottedToolTestServer.class, "server a.b"));

            RegisterManualResult result = own.registerManual(REGISTRY.callTemplateFromMap(manualWithServers(
                    "colliding", servers)));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).containsExactly("Tool name 'a.b.identify' stands for 'b.identify' of MCP"
                    + " server 'a' and for 'identify' of MCP server 'a.b'");
            assertThatThrownBy(() -> own.callTool("colliding.a.b.identify", Map.of()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static UtcpRegistry registryWithTimeout(Duration timeout) {
        UtcpRegistry registry = UtcpRegistry.fromServiceLoader(McpStdioTest.class.getClassLoader());
        registry.registerCommunicationProtocolFactory(McpCallTemplate.TYPE, () -> new McpCommunicationProtocol(registry
                .httpClientFactory(), registry.jsonCodec(), timeout), true);
        return registry;
    }

    private static McpCallTemplate template(Map<String, Object> manual) {
        return (McpCallTemplate) REGISTRY.callTemplateFromMap(manual);
    }

    /** Calls the {@code process} tool of the template's {@code test} server through a protocol directly. */
    private static Map<?, ?> process(McpCommunicationProtocol protocol, McpCallTemplate template) {
        return (Map<?, ?>) protocol.callTool(client, template.name() + ".test.process", Map.of(), template);
    }

    /** Starts {@code count} calls of the {@code process} tool at once and returns the server process IDs they saw. */
    private static Set<Object> processIdsOfConcurrentCalls(McpCommunicationProtocol protocol, McpCallTemplate template,
            int count) throws InterruptedException, ExecutionException {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Object>> calls = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                calls.add(executor.submit(() -> process(protocol, template).get("pid")));
            }
            Set<Object> processIds = new HashSet<>();
            for (Future<Object> call : calls) {
                processIds.add(call.get());
            }
            return processIds;
        }
    }

    private static void killAndAwaitExit(long pid) throws InterruptedException, ExecutionException,
            TimeoutException {
        ProcessHandle server = ProcessHandle.of(pid).orElseThrow();
        server.destroyForcibly();
        server.onExit().get(10, TimeUnit.SECONDS);
    }

    /** Tells whether the process is gone within a few seconds. */
    private static boolean exitsSoon(long pid) throws InterruptedException, ExecutionException {
        Optional<ProcessHandle> handle = ProcessHandle.of(pid);
        if (handle.isEmpty()) {
            return true;
        }
        try {
            handle.get().onExit().get(10, TimeUnit.SECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        }
    }

    private static long pid(UtcpClient utcp, String manual) {
        Map<?, ?> process = (Map<?, ?>) utcp.callTool(manual + ".test.process", Map.of());
        return ((Number) process.get("pid")).longValue();
    }

    private static Map<?, ?> serversOf(Map<String, Object> manual) {
        return (Map<?, ?>) ((Map<?, ?>) manual.get("config")).get("mcpServers");
    }

    /** Returns a manual call template with the given servers and without resources as tools. */
    private static Map<String, Object> manualWithServers(String name, Map<String, Object> servers) {
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("name", name);
        manual.put("call_template_type", "mcp");
        manual.put("config", Map.of("mcpServers", servers));
        return manual;
    }

    /** Returns a server entry running the main class with {@code CONFIGURED} set to the given value. */
    private static Map<String, Object> serverEntry(Class<?> mainClass, String configured) {
        return Map.of("command", Path.of(System.getProperty("java.home"), "bin", "java").toString(), "args", List.of(
                "-cp", System.getProperty("java.class.path"), mainClass.getName()), "env",
                Map.of("CONFIGURED",
                        configured));
    }

    /**
     * Returns a manual call template with one server running {@link StdioTestServer}.
     *
     * @param name the manual name
     * @param server the server name
     * @param resources whether resources are registered as tools
     * @param extra additional fields of the server entry
     */
    static Map<String, Object> manual(String name, String server, boolean resources, Map<String, Object> extra) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("command", Path.of(System.getProperty("java.home"), "bin", "java").toString());
        entry.put("args", List.of("-cp", System.getProperty("java.class.path"), StdioTestServer.class.getName()));
        entry.putAll(extra);
        Map<String, Object> manual = new LinkedHashMap<>();
        manual.put("name", name);
        manual.put("call_template_type", "mcp");
        manual.put("config", Map.of("mcpServers", Map.of(server, entry)));
        manual.put("register_resources_as_tools", resources);
        return manual;
    }
}
