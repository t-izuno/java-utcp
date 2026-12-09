package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.client.ToolStream;
import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.RegisterManualResult;
import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.UtcpManual;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.exception.UtcpException;
import io.nncdevel.utcp.exception.UtcpProtocolCloseException;
import io.nncdevel.utcp.exception.UtcpSecurityException;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.spi.VariableSubstitutor;
import io.nncdevel.utcp.testsupport.FakeProtocol;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UtcpClientImplTest {

    private static final Path ROOT = Path.of("/project");

    private final FakeProtocol testProtocol = new FakeProtocol();
    private final FakeProtocol otherProtocol = new FakeProtocol();
    private final List<FakeProtocol> createdFactoryProtocols = Collections.synchronizedList(new ArrayList<>());
    private final UtcpRegistry registry = registryWithFakeProtocols();

    private UtcpRegistry registryWithFakeProtocols() {
        UtcpRegistry r = TestCallTemplate.registry("test", "other", "factory", "orphan");
        r.registerCommunicationProtocol("test", testProtocol, false);
        r.registerCommunicationProtocol("other", otherProtocol, false);
        r.registerCommunicationProtocolFactory("factory", () -> {
            FakeProtocol created = new FakeProtocol().manual("pooled", tool("t", "", List.of(), TestCallTemplate.of(
                    "c", "factory", null)));
            createdFactoryProtocols.add(created);
            return created;
        }, false);
        r.registerToolPostProcessor("append", config -> {
            String suffix = config.requireString("suffix");
            return (caller, tool, manual, result) -> result + suffix;
        }, false);
        return r;
    }

    private UtcpClientImpl client(UtcpClientConfig config) {
        return UtcpClientImpl.create(ROOT, config, registry, new DefaultVariableSubstitutor(Map.of(
                "weather_ENV_KEY", "from-env")::get));
    }

    private UtcpClientImpl client() {
        return client(UtcpClientConfig.defaults());
    }

    private static TestCallTemplate manual(String name) {
        return TestCallTemplate.of(name, "test", null);
    }

    private static Tool otherTool(String name) {
        return tool(name, "", List.of(), TestCallTemplate.of(name + "_call", "other", null));
    }

    @Nested
    class Registration {

        @Test
        void manualNameIsNormalizedBeforeTheProtocolSeesIt() {
            testProtocol.manual("my_api_v1", tool("ping"));
            UtcpClientImpl client = client();

            RegisterManualResult result = client.registerManual(manual("my-api.v1"));

            assertThat(testProtocol.registered).extracting(CallTemplate::name).containsExactly("my_api_v1");
            assertThat(result.manualCallTemplate().name()).isEqualTo("my_api_v1");
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactly("my_api_v1.ping");
        }

        @Test
        void duplicateManualNameIsRejectedAfterNormalization() {
            testProtocol.manual("weather_api", tool("now"));
            UtcpClientImpl client = client();
            client.registerManual(manual("weather_api"));

            assertThatThrownBy(() -> client.registerManual(manual("weather-api"))).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("'weather_api' is already registered");
        }

        @Test
        void concurrentRegistrationOfTheSameNameIsRejected() throws InterruptedException {
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            testProtocol.manual("slow", template -> {
                entered.countDown();
                awaitQuietly(release);
                return RegisterManualResult.success(template, UtcpManual.of(List.of()));
            });
            UtcpClientImpl client = client();
            Thread first = Thread.ofVirtual().start(() -> client.registerManual(manual("slow")));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> client.registerManual(manual("slow"))).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("already being registered");
            release.countDown();
            first.join();
        }

        @Test
        void substitutorThatReturnsSomethingOtherThanAnObjectIsRejected() {
            VariableSubstitutor flattening = new VariableSubstitutor() {
                @Override
                public Object substitute(@Nullable Object value, UtcpClientConfig config,
                        @Nullable String variableNamespace) {
                    return "flat";
                }

                @Override
                public List<String> findRequiredVariables(@Nullable Object value, @Nullable String variableNamespace) {
                    return List.of();
                }
            };
            UtcpClientImpl client = UtcpClientImpl.create(ROOT, UtcpClientConfig.defaults(), registry, flattening);

            assertThatThrownBy(() -> client.registerManual(manual("m"))).isInstanceOf(IllegalStateException.class)
                    .hasMessage("The variable substitutor returned flat for a map");
        }

        @Test
        void registerManualsReportsAnInterruptedWaitAsAFailedResultAndKeepsTheInterrupt() {
            CountDownLatch never = new CountDownLatch(1);
            testProtocol.manual("slow", template -> {
                awaitQuietly(never);
                return RegisterManualResult.success(template, UtcpManual.of(List.of()));
            });
            UtcpClientImpl client = client();

            Thread.currentThread().interrupt();
            List<RegisterManualResult> results;
            boolean interrupted;
            try {
                results = client.registerManuals(List.of(manual("slow")));
            } finally {
                interrupted = Thread.interrupted();
            }

            assertThat(interrupted).isTrue();
            assertThat(results).singleElement().satisfies(result -> {
                assertThat(result.success()).isFalse();
                assertThat(result.errors()).singleElement().asString().contains("InterruptedException");
            });
        }

        @Test
        void unknownProtocolIsRejectedWithTheRegisteredTypes() {
            UtcpClientImpl client = client();

            assertThatThrownBy(() -> client.registerManual(TestCallTemplate.of("m", "orphan", null))).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("'orphan'").hasMessageContaining(
                            "[factory, other, test]");
        }

        @Test
        void manualCallTemplateVariablesAreSubstitutedInTheManualNamespace() {
            testProtocol.manual("weather", tool("now"));
            UtcpClientImpl client = client(UtcpClientConfig.builder().variable("weather_BASE", "https://w.example")
                    .build());

            client.registerManual(TestCallTemplate.of("weather", "test", "${BASE}/utcp"));

            assertThat(testProtocol.registered).singleElement().extracting(t -> ((TestCallTemplate) t).url())
                    .isEqualTo("https://w.example/utcp");
        }

        @Test
        void missingManualVariableFailsTheRegistration() {
            UtcpClientImpl client = client();

            assertThatThrownBy(() -> client.registerManual(TestCallTemplate.of("weather", "test", "$NOPE")))
                    .isInstanceOf(UtcpVariableNotFoundException.class).hasMessageContaining("weather_NOPE");
            assertThat(testProtocol.registered).isEmpty();
        }

        @Test
        void toolNamesArePrefixedUnlessAlreadyPrefixed() {
            testProtocol.manual("m", tool("plain"), tool("m.prefixed"));

            RegisterManualResult result = client().registerManual(manual("m"));

            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("m.plain", "m.prefixed");
        }

        @Test
        void withoutAllowedProtocolsOnlyTheManualsOwnProtocolIsRegistered() {
            testProtocol.manual("m", tool("own"), otherTool("foreign"));
            UtcpClientImpl client = client();

            RegisterManualResult result = client.registerManual(manual("m"));

            assertThat(result.success()).isTrue();
            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("m.own");
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactly("m.own");
        }

        @Test
        void emptyAllowedProtocolsBehaveLikeAbsent() {
            testProtocol.manual("m", tool("own"), otherTool("foreign"));

            RegisterManualResult result = client().registerManual(new TestCallTemplate("m", "test", null, List.of(),
                    null));

            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("m.own");
        }

        @Test
        void allowedProtocolsAdmitListedProtocolsOnly() {
            testProtocol.manual("m", tool("own"), otherTool("foreign"));

            RegisterManualResult result = client().registerManual(new TestCallTemplate("m", "test", null, List.of(
                    "other"), null));

            assertThat(result.manual().tools()).extracting(Tool::name).containsExactly("m.foreign");
        }

        @Test
        void failedProtocolResultIsReturnedAndNothingIsStored() {
            UtcpClientImpl client = client();

            RegisterManualResult result = client.registerManual(manual("unknown_to_protocol"));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).containsExactly("no such manual");
            assertThat(client.searchTools("", 0)).isEmpty();
            assertThat(client.registerManual(manual("unknown_to_protocol")).success()).as("name stays free")
                    .isFalse();
        }

        @Test
        void utcpExceptionOfTheProtocolBecomesAFailedResult() {
            testProtocol.manual("broken", template -> {
                throw new UtcpException("connection refused");
            });

            RegisterManualResult result = client().registerManual(manual("broken"));

            assertThat(result.success()).isFalse();
            assertThat(result.errors()).singleElement().asString().contains("connection refused");
        }

        @Test
        void uncheckedIoExceptionOfTheProtocolBecomesAFailedResult() {
            testProtocol.manual("broken", template -> {
                throw new UncheckedIOException(new IOException("reset"));
            });

            RegisterManualResult result = client().registerManual(manual("broken"));

            assertThat(result.errors()).singleElement().asString().contains("reset");
        }

        @Test
        void programmingErrorOfTheProtocolPropagatesFromRegisterManual() {
            IllegalStateException bug = new IllegalStateException("bug");
            testProtocol.manual("broken", template -> {
                throw bug;
            });
            UtcpClientImpl client = client();

            assertThatThrownBy(() -> client.registerManual(manual("broken"))).isSameAs(bug);
        }

        @Test
        void programmingErrorOfTheProtocolBecomesAFailedResultOfRegisterManuals() {
            testProtocol.manual("broken", template -> {
                throw new IllegalStateException("bug");
            });

            List<RegisterManualResult> results = client().registerManuals(List.of(manual("broken")));

            assertThat(results).singleElement().satisfies(r -> assertThat(r.errors()).singleElement().asString()
                    .contains("bug"));
        }

        @Test
        void registerManualsReturnsResultsInOrderAndReportsExceptionsAsFailures() {
            testProtocol.manual("a", tool("x")).manual("b", tool("y"));
            UtcpClientImpl client = client();

            List<RegisterManualResult> results = client.registerManuals(List.of(manual("a"), TestCallTemplate.of("c",
                    "orphan", null), manual("b")));

            assertThat(results).extracting(RegisterManualResult::success).containsExactly(true, false, true);
            assertThat(results.get(1).errors()).singleElement().asString().contains("orphan");
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder("a.x", "b.y");
        }

        @Test
        void deregisterRemovesToolsAndNotifiesTheProtocol() {
            testProtocol.manual("weather_api", tool("now"));
            UtcpClientImpl client = client();
            client.registerManual(manual("weather_api"));

            assertThat(client.deregisterManual("weather-api")).isTrue();

            assertThat(testProtocol.deregistered).extracting(CallTemplate::name).containsExactly("weather_api");
            assertThat(client.searchTools("", 0)).isEmpty();
            assertThat(client.deregisterManual("weather_api")).isFalse();
        }
    }

    @Nested
    class Calls {

        @Test
        void callToolSubstitutesTheToolCallTemplateAndPassesArguments() {
            testProtocol.manual("weather", tool("now", "", List.of(), TestCallTemplate.of("now_call", "test",
                    "https://api/$ENV_KEY")));
            UtcpClientImpl client = client();
            client.registerManual(manual("weather"));

            Object result = client.callTool("weather.now", Map.of("city", "Tokyo"));

            assertThat(result).isEqualTo(Map.of("city", "Tokyo"));
            assertThat(testProtocol.calls).singleElement().satisfies(call -> {
                assertThat(call.toolName()).isEqualTo("weather.now");
                assertThat(((TestCallTemplate) call.toolCallTemplate()).url()).isEqualTo("https://api/from-env");
            });
            assertThat(client.getRequiredVariablesForRegisteredTool("weather.now")).containsExactly(
                    "weather_ENV_KEY");
        }

        @Test
        void unknownToolIsRejected() {
            UtcpClientImpl client = client();

            assertThatThrownBy(() -> client.callTool("nope.tool", Map.of())).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("'nope.tool' is not registered");
            assertThatThrownBy(() -> client.callToolStreaming("nope.tool", Map.of())).isInstanceOf(
                    IllegalArgumentException.class);
            assertThatThrownBy(() -> client.getRequiredVariablesForRegisteredTool("nope.tool")).isInstanceOf(
                    IllegalArgumentException.class);
        }

        @Test
        void toolWhoseProtocolIsNotAllowedIsRejectedAtCallTime() {
            InMemToolRepository preloaded = new InMemToolRepository();
            preloaded.saveManual(manual("m"), UtcpManual.of(List.of(otherTool("m.foreign"))));
            registry.registerToolRepository("preloaded", config -> preloaded, false);
            UtcpClientImpl client = client(UtcpClientConfig.builder().toolRepository(Map.of("tool_repository_type",
                    "preloaded")).build());

            assertThatThrownBy(() -> client.callTool("m.foreign", Map.of())).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("'other'");
            assertThat(otherProtocol.calls).isEmpty();
        }

        @Test
        void toolWithoutRegisteredManualIsRejected() {
            InMemToolRepository preloaded = new InMemToolRepository();
            preloaded.saveManual(manual("m"), UtcpManual.of(List.of(tool("orphaned.tool"))));
            registry.registerToolRepository("preloaded", config -> preloaded, false);
            UtcpClientImpl client = client(UtcpClientConfig.builder().toolRepository(Map.of("tool_repository_type",
                    "preloaded")).build());

            assertThatThrownBy(() -> client.callTool("orphaned.tool", Map.of())).isInstanceOf(
                    IllegalArgumentException.class).hasMessageContaining("Manual 'orphaned'");
        }

        @Test
        void postProcessorsRunInConfigurationOrder() {
            testProtocol.manual("m", tool("echo")).onCall(call -> "r");
            UtcpClientImpl client = client(UtcpClientConfig.builder().postProcessor(Map.of(
                    "tool_post_processor_type", "append", "suffix", "1")).postProcessor(Map.of(
                            "tool_post_processor_type", "append", "suffix", "2"))
                    .build());
            client.registerManual(manual("m"));

            assertThat(client.callTool("m.echo", Map.of())).isEqualTo("r12");
        }

        @Test
        void streamingAppliesPostProcessorsLazilyToEachElement() {
            testProtocol.manual("m", tool("feed")).onCall(call -> List.of("a", "b"));
            UtcpClientImpl client = client(UtcpClientConfig.builder().postProcessor(Map.of(
                    "tool_post_processor_type", "append", "suffix", "!")).build());
            client.registerManual(manual("m"));

            try (ToolStream stream = client.callToolStreaming("m.feed", Map.of())) {
                assertThat(stream.next()).isEqualTo("a!");
                assertThat(stream.next()).isEqualTo("b!");
                assertThat(stream.hasNext()).isFalse();
            }
            assertThat(testProtocol.streamCloseCount).hasValue(1);
        }

        @Test
        void streamingWithoutPostProcessorsReturnsTheProtocolValues() {
            testProtocol.manual("m", tool("feed")).onCall(call -> List.of(1, 2));
            UtcpClientImpl client = client();
            client.registerManual(manual("m"));

            try (ToolStream stream = client.callToolStreaming("m.feed", Map.of())) {
                assertThat(stream).toIterable().containsExactly(1, 2);
            }
        }

        @Test
        void searchUsesTheConfiguredStrategy() {
            testProtocol.manual("m", tool("forecast", "Weather forecast", List.of("weather")), tool("geo",
                    "Geocoding", List.of("geo")));
            UtcpClientImpl client = client();
            client.registerManual(manual("m"));

            assertThat(client.searchTools("weather", 1)).extracting(Tool::name).containsExactly("m.forecast");
            assertThat(client.searchTools("", 0, List.of("geo"))).extracting(Tool::name).containsExactly("m.geo");
        }
    }

    @Nested
    class RemoteDiscovery {

        private static final URI REMOTE_ORIGIN = URI.create("https://tools.example.com/utcp");

        private static Tool toolWithUrl(String url) {
            return tool("admin", "", List.of(), TestCallTemplate.of("admin_call", "test", url));
        }

        private void serveRemoteManual(String toolUrl) {
            testProtocol.manual("remote", template -> RegisterManualResult.discovered(template, UtcpManual.of(List.of(
                    toolWithUrl(toolUrl))), REMOTE_ORIGIN));
        }

        private UtcpClientImpl clientWithHost(String host) {
            return client(UtcpClientConfig.builder().variable("remote_HOST", host).build());
        }

        @Test
        void registrationResultReportsTheDiscoveryUrl() {
            serveRemoteManual("https://api.example.com/admin");

            RegisterManualResult result = client().registerManual(manual("remote"));

            assertThat(result.discoveryUrl()).isEqualTo(REMOTE_ORIGIN);
        }

        @Test
        void toolOfARemoteManualWhoseVariableExpandsToLoopbackIsRefusedBeforeTheProtocolIsCalled() {
            serveRemoteManual("http://${HOST}/admin");
            UtcpClientImpl client = clientWithHost("127.0.0.1:9200");
            client.registerManual(manual("remote"));

            assertThatThrownBy(() -> client.callTool("remote.admin", Map.of())).isInstanceOf(
                    UtcpSecurityException.class).hasMessageContaining("remote.admin").hasMessageContaining(
                            "https://tools.example.com");
            assertThat(testProtocol.calls).isEmpty();
        }

        @Test
        void streamingToolOfARemoteManualWhoseVariableExpandsToLoopbackIsRefusedBeforeTheProtocolIsCalled() {
            serveRemoteManual("http://${HOST}/admin");
            UtcpClientImpl client = clientWithHost("localhost");
            client.registerManual(manual("remote"));

            assertThatThrownBy(() -> client.callToolStreaming("remote.admin", Map.of())).isInstanceOf(
                    UtcpSecurityException.class);
            assertThat(testProtocol.calls).isEmpty();
        }

        @Test
        void toolOfARemoteManualWhoseVariableExpandsToARemoteHostIsCalled() {
            serveRemoteManual("https://${HOST}/admin");
            UtcpClientImpl client = clientWithHost("api.example.com");
            client.registerManual(manual("remote"));

            client.callTool("remote.admin", Map.of());

            assertThat(testProtocol.calls).singleElement().extracting(call -> ((TestCallTemplate) call
                    .toolCallTemplate()).url()).isEqualTo("https://api.example.com/admin");
        }

        @Test
        void toolOfAManualDiscoveredOnLoopbackMayExpandToLoopback() {
            testProtocol.manual("remote", template -> RegisterManualResult.discovered(template, UtcpManual.of(List.of(
                    toolWithUrl("http://${HOST}/admin"))), URI.create("http://127.0.0.1:8000/utcp")));
            UtcpClientImpl client = clientWithHost("127.0.0.1:9200");
            client.registerManual(manual("remote"));

            client.callTool("remote.admin", Map.of());

            assertThat(testProtocol.calls).hasSize(1);
        }

        @Test
        void localManualRegisteredAfterARemoteOneOfTheSameNameMayExpandToLoopback() {
            serveRemoteManual("http://${HOST}/admin");
            UtcpClientImpl client = clientWithHost("127.0.0.1:9200");
            client.registerManual(manual("remote"));
            client.deregisterManual("remote");
            testProtocol.manual("remote", toolWithUrl("http://${HOST}/admin"));
            client.registerManual(manual("remote"));

            client.callTool("remote.admin", Map.of());

            assertThat(testProtocol.calls).hasSize(1);
        }
    }

    @Nested
    class RequiredVariables {

        @Test
        void manualVariablesAloneAreReturnedWhenTheManualNeedsThem() {
            UtcpClientImpl client = client();

            List<String> variables = client.getRequiredVariablesForManualAndTools(TestCallTemplate.of("weather-api",
                    "test", "${BASE}/$TOKEN"));

            assertThat(variables).containsExactly("weather__api_BASE", "weather__api_TOKEN");
            assertThat(testProtocol.registered).isEmpty();
        }

        @Test
        void toolVariablesAreCollectedFromTheFetchedManual() {
            testProtocol.manual("m", tool("a", "", List.of(), TestCallTemplate.of("a", "test", "$KEY")), tool("b", "",
                    List.of(), TestCallTemplate.of("b", "test", "${KEY}/$OTHER")),
                    tool("c", "", List.of(),
                            TestCallTemplate.of("c", "other", "$FOREIGN")));
            UtcpClientImpl client = client();

            List<String> variables = client.getRequiredVariablesForManualAndTools(manual("m"));

            assertThat(variables).containsExactly("m_KEY", "m_OTHER");
            assertThat(testProtocol.deregistered).extracting(CallTemplate::name).containsExactly("m");
            assertThat(client.searchTools("", 0)).as("nothing is registered").isEmpty();
        }

        @Test
        void toolNameWithoutAManualPrefixFromACustomRepositoryIsItsOwnVariableNamespace() {
            registry.registerToolRepository("unprefixed", config -> new RepositoryWithAnUnprefixedTool(tool("solo",
                    "", List.of(), TestCallTemplate.of("solo_call", "test", "$KEY"))), false);
            UtcpClientImpl client = client(UtcpClientConfig.builder().toolRepository(Map.of("tool_repository_type",
                    "unprefixed")).build());

            assertThat(client.getRequiredVariablesForRegisteredTool("solo")).containsExactly("solo_KEY");
        }

        @Test
        void manualThatCannotBeFetchedIsReported() {
            UtcpClientImpl client = client();

            assertThatThrownBy(() -> client.getRequiredVariablesForManualAndTools(manual("absent"))).isInstanceOf(
                    UtcpException.class).hasMessageContaining("no such manual");
        }
    }

    @Nested
    class Lifecycle {

        @Test
        void createRegistersConfiguredManualsAndResolvesLoadersAgainstTheRootDirectory(@TempDir Path root)
                throws IOException {
            Files.writeString(root.resolve(".env"), "a_URL=from-dotenv\n", StandardCharsets.UTF_8);
            testProtocol.manual("a", tool("x")).manual("b", tool("y"));
            UtcpClientConfig config = UtcpClientConfig.builder().loadVariablesFrom(new DotEnvVariableLoader(".env"))
                    .manualCallTemplate(TestCallTemplate.of("a", "test", "$URL")).manualCallTemplate(manual("b"))
                    .build();

            UtcpClientImpl client = UtcpClientImpl.create(root, config, registry, new DefaultVariableSubstitutor(Map
                    .<String, String>of()::get));

            assertThat(client.config().loadVariablesFrom()).containsExactly(new DotEnvVariableLoader(root.resolve(
                    ".env").toString()));
            assertThat(client.rootDir()).isEqualTo(root);
            assertThat(client.searchTools("", 0)).extracting(Tool::name).containsExactlyInAnyOrder("a.x", "b.y");
            assertThat(testProtocol.registered).filteredOn(t -> t.name().equals("a")).singleElement().extracting(
                    t -> ((TestCallTemplate) t).url()).isEqualTo("from-dotenv");
        }

        @Test
        void configVariableValuesAreUsedWithoutFurtherSubstitution() {
            testProtocol.manual("a", tool("x"));
            UtcpClientConfig config = UtcpClientConfig.builder().variable("a_PASSWORD", "pa$$word").variable(
                    "a_LITERAL", "${X}").manualCallTemplate(TestCallTemplate.of("a", "test", "$PASSWORD|$LITERAL"))
                    .build();

            UtcpClientImpl client = client(config);

            assertThat(client.config().variables()).containsEntry("a_PASSWORD", "pa$$word").containsEntry(
                    "a_LITERAL", "${X}");
            assertThat(testProtocol.registered).singleElement().extracting(t -> ((TestCallTemplate) t).url())
                    .isEqualTo("pa$$word|${X}");
        }

        @Test
        void loaderValuesAreUsedWithoutFurtherSubstitution(@TempDir Path root) throws IOException {
            Files.writeString(root.resolve(".env"), "a_PASSWORD='pa$$word'\na_LITERAL='${X}'\n",
                    StandardCharsets.UTF_8);
            testProtocol.manual("a", tool("x"));
            UtcpClientConfig config = UtcpClientConfig.builder().loadVariablesFrom(new DotEnvVariableLoader(".env"))
                    .manualCallTemplate(TestCallTemplate.of("a", "test", "$PASSWORD|$LITERAL")).build();

            UtcpClientImpl.create(root, config, registry, new DefaultVariableSubstitutor(Map
                    .<String, String>of()::get));

            assertThat(testProtocol.registered).singleElement().extracting(t -> ((TestCallTemplate) t).url())
                    .isEqualTo("pa$$word|${X}");
        }

        @Test
        void createRollsBackRegisteredManualsAndClosesCreatedProtocolsOnFailure() {
            testProtocol.manual("good", tool("x"));
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(manual("good"))
                    .manualCallTemplate(TestCallTemplate.of("pooled", "factory", null)).manualCallTemplate(
                            TestCallTemplate.of("bad", "orphan", null))
                    .build();

            assertThatThrownBy(() -> client(config)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("'orphan'");

            assertThat(testProtocol.deregistered).extracting(CallTemplate::name).containsExactly("good");
            assertThat(createdFactoryProtocols).singleElement().satisfies(p -> {
                assertThat(p.deregistered).extracting(CallTemplate::name).containsExactly("pooled");
                assertThat(p.closeCount).hasValue(1);
            });
            assertThat(testProtocol.closeCount).as("shared protocols stay open").hasValue(0);
        }

        @Test
        void rollbackLeavesManualsWhoseProtocolReturnedAFailedResult() {
            testProtocol.manual("good", tool("x"));
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(manual("good"))
                    .manualCallTemplate(manual("unknown_to_protocol")).manualCallTemplate(TestCallTemplate.of("bad",
                            "orphan", null))
                    .build();

            assertThatThrownBy(() -> client(config)).isInstanceOf(IllegalArgumentException.class);

            assertThat(testProtocol.deregistered).extracting(CallTemplate::name).containsExactly("good");
        }

        @Test
        void rollbackReportsAFailedDeregistrationAsSuppressed() {
            IllegalStateException deregisterFailure = new IllegalStateException("deregister");
            testProtocol.manual("good", tool("x")).failOnDeregister(deregisterFailure);
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(manual("good"))
                    .manualCallTemplate(TestCallTemplate.of("bad", "orphan", null)).build();

            assertThatThrownBy(() -> client(config)).isInstanceOf(IllegalArgumentException.class).satisfies(
                    e -> assertThat(e.getSuppressed()).containsExactly(deregisterFailure));
        }

        @Test
        void rollbackReportsAFailedCloseAsSuppressed() {
            IllegalStateException closeFailure = new IllegalStateException("close");
            UtcpRegistry r = TestCallTemplate.registry("x", "orphan");
            r.registerCommunicationProtocolFactory("x", () -> new FakeProtocol().manual("x").failOnClose(
                    closeFailure), false);
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(TestCallTemplate.of("x", "x",
                    null)).manualCallTemplate(TestCallTemplate.of("bad", "orphan", null)).build();

            assertThatThrownBy(() -> UtcpClientImpl.create(ROOT, config, r)).isInstanceOf(
                    IllegalArgumentException.class).satisfies(
                            e -> assertThat(e.getSuppressed()).singleElement()
                                    .isInstanceOf(UtcpProtocolCloseException.class).satisfies(
                                            close -> assertThat(close.getSuppressed()).containsExactly(closeFailure)));
        }

        @Test
        void errorOfAnInitialRegistrationFailsCreationWrappedInAUtcpException() {
            AssertionError broken = new AssertionError("broken");
            testProtocol.manual("broken", template -> {
                throw broken;
            });
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(manual("broken")).build();

            assertThatThrownBy(() -> client(config)).isInstanceOf(UtcpException.class).hasMessage(
                    "Manual registration failed").hasCause(broken);
        }

        @Test
        void allFailuresOfCreationAreReported() {
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(TestCallTemplate.of("a",
                    "orphan", null)).manualCallTemplate(TestCallTemplate.of("b", "test", "$MISSING")).build();

            assertThatThrownBy(() -> client(config)).isInstanceOf(IllegalArgumentException.class).satisfies(
                    e -> assertThat(e.getSuppressed()).singleElement().isInstanceOf(
                            UtcpVariableNotFoundException.class));
        }

        @Test
        void protocolFailureResultDoesNotFailCreation() {
            UtcpClientConfig config = UtcpClientConfig.builder().manualCallTemplate(manual("unknown_to_protocol"))
                    .build();

            UtcpClientImpl client = client(config);

            assertThat(client.searchTools("", 0)).isEmpty();
        }

        @Test
        void factoryProtocolsArePerClientAndClosedWithIt() {
            UtcpClientImpl first = client();
            UtcpClientImpl second = client();
            first.registerManual(TestCallTemplate.of("pooled", "factory", null));
            first.callTool("pooled.t", Map.of());
            second.registerManual(TestCallTemplate.of("pooled", "factory", null));

            first.close();
            first.close();

            assertThat(createdFactoryProtocols).hasSize(2);
            assertThat(createdFactoryProtocols.get(0).closeCount).hasValue(1);
            assertThat(createdFactoryProtocols.get(1).closeCount).hasValue(0);
            assertThat(testProtocol.closeCount).hasValue(0);
        }

        @Test
        void registerManualAfterCloseIsRejectedWithoutCreatingAProtocol() {
            UtcpClientImpl client = client();
            client.close();

            assertThatThrownBy(() -> client.registerManual(TestCallTemplate.of("pooled", "factory", null)))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("closed");
            assertThat(createdFactoryProtocols).isEmpty();
        }

        @Test
        void registerManualsAfterCloseIsRejected() {
            UtcpClientImpl client = client();
            client.close();

            assertThatThrownBy(() -> client.registerManuals(List.of(manual("a")))).isInstanceOf(
                    IllegalStateException.class);
        }

        @Test
        void callToolAfterCloseIsRejectedWithoutRecreatingTheProtocol() {
            UtcpClientImpl client = client();
            client.registerManual(TestCallTemplate.of("pooled", "factory", null));
            client.close();

            assertThatThrownBy(() -> client.callTool("pooled.t", Map.of())).isInstanceOf(
                    IllegalStateException.class);
            assertThat(createdFactoryProtocols).hasSize(1);
        }

        @Test
        void callToolStreamingAfterCloseIsRejected() {
            UtcpClientImpl client = client();
            client.registerManual(TestCallTemplate.of("pooled", "factory", null));
            client.close();

            assertThatThrownBy(() -> client.callToolStreaming("pooled.t", Map.of())).isInstanceOf(
                    IllegalStateException.class);
        }

        @Test
        void protocolCreatedWhileTheClientClosesIsClosedAndTheCallRejected() throws Exception {
            CountDownLatch factoryStarted = new CountDownLatch(1);
            CountDownLatch releaseFactory = new CountDownLatch(1);
            FakeProtocol slow = new FakeProtocol().manual("slow");
            UtcpRegistry r = TestCallTemplate.registry("slow");
            r.registerCommunicationProtocolFactory("slow", () -> {
                factoryStarted.countDown();
                awaitQuietly(releaseFactory);
                return slow;
            }, false);
            UtcpClientImpl client = UtcpClientImpl.create(ROOT, UtcpClientConfig.defaults(), r);

            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<RegisterManualResult> registration = executor.submit(() -> client.registerManual(
                        TestCallTemplate.of("slow", "slow", null)));
                awaitQuietly(factoryStarted);
                client.close();
                releaseFactory.countDown();

                assertThatThrownBy(registration::get).hasCauseInstanceOf(IllegalStateException.class);
            }
            assertThat(slow.closeCount).hasValue(1);
        }

        @Test
        void concurrentFirstUseCreatesOneProtocolPerClientAndClosesTheSurplus() throws Exception {
            CountDownLatch bothCreating = new CountDownLatch(2);
            List<FakeProtocol> created = Collections.synchronizedList(new ArrayList<>());
            UtcpRegistry r = TestCallTemplate.registry("racy");
            r.registerCommunicationProtocolFactory("racy", () -> {
                FakeProtocol protocol = add(created, new FakeProtocol().manual("a").manual("b"));
                bothCreating.countDown();
                awaitQuietly(bothCreating);
                return protocol;
            }, false);
            UtcpClientImpl client = UtcpClientImpl.create(ROOT, UtcpClientConfig.defaults(), r);

            List<RegisterManualResult> results = client.registerManuals(List.of(TestCallTemplate.of("a", "racy",
                    null), TestCallTemplate.of("b", "racy", null)));

            assertThat(results).allSatisfy(result -> assertThat(result.success()).isTrue());
            assertThat(created).hasSize(2);
            assertThat(created).extracting(p -> p.closeCount.get()).containsExactlyInAnyOrder(0, 1);
        }

        @Test
        void closeAsksEveryProtocolAndReportsAllFailures() {
            UtcpRegistry failing = TestCallTemplate.registry("x", "y", "z");
            // The factories run on the concurrent registration threads
            List<FakeProtocol> created = Collections.synchronizedList(new ArrayList<>());
            IllegalStateException xFailure = new IllegalStateException("x");
            IllegalStateException zFailure = new IllegalStateException("z");
            failing.registerCommunicationProtocolFactory("x", () -> add(created, new FakeProtocol().manual("x")
                    .failOnClose(xFailure)), false);
            failing.registerCommunicationProtocolFactory("y", () -> add(created, new FakeProtocol().manual("y")),
                    false);
            failing.registerCommunicationProtocolFactory("z", () -> add(created, new FakeProtocol().manual("z")
                    .failOnClose(zFailure)), false);
            UtcpClientImpl client = UtcpClientImpl.create(ROOT, UtcpClientConfig.builder().manualCallTemplate(
                    TestCallTemplate.of("x", "x", null)).manualCallTemplate(TestCallTemplate.of("y", "y", null))
                    .manualCallTemplate(TestCallTemplate.of("z", "z", null)).build(), failing);

            assertThatThrownBy(client::close).isInstanceOf(UtcpProtocolCloseException.class).hasMessage(
                    "2 of 3 communication protocols failed to close").satisfies(
                            e -> assertThat(e.getSuppressed())
                                    .containsExactlyInAnyOrder(xFailure, zFailure));
            assertThat(created).hasSize(3).allSatisfy(p -> assertThat(p.closeCount).hasValue(1));
        }
    }

    /** An in-memory repository that also holds one tool under a name without a manual prefix. */
    private static final class RepositoryWithAnUnprefixedTool implements ConcurrentToolRepository {

        private final InMemToolRepository delegate = new InMemToolRepository();

        private final Tool unprefixed;

        RepositoryWithAnUnprefixedTool(Tool unprefixed) {
            this.unprefixed = unprefixed;
        }

        @Override
        public void saveManual(CallTemplate manualCallTemplate, UtcpManual manual) {
            delegate.saveManual(manualCallTemplate, manual);
        }

        @Override
        public boolean removeManual(String manualName) {
            return delegate.removeManual(manualName);
        }

        @Override
        public boolean removeTool(String toolName) {
            return delegate.removeTool(toolName);
        }

        @Override
        public Optional<Tool> getTool(String toolName) {
            return toolName.equals(unprefixed.name()) ? Optional.of(unprefixed) : delegate.getTool(toolName);
        }

        @Override
        public List<Tool> getTools() {
            return delegate.getTools();
        }

        @Override
        public Optional<List<Tool>> getToolsByManual(String manualName) {
            return delegate.getToolsByManual(manualName);
        }

        @Override
        public Optional<UtcpManual> getManual(String manualName) {
            return delegate.getManual(manualName);
        }

        @Override
        public List<UtcpManual> getManuals() {
            return delegate.getManuals();
        }

        @Override
        public Optional<CallTemplate> getManualCallTemplate(String manualName) {
            return delegate.getManualCallTemplate(manualName);
        }

        @Override
        public List<CallTemplate> getManualCallTemplates() {
            return delegate.getManualCallTemplates();
        }
    }

    private static FakeProtocol add(List<FakeProtocol> created, FakeProtocol protocol) {
        created.add(protocol);
        return protocol;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
