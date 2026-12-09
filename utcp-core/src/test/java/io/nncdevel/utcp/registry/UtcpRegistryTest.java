package io.nncdevel.utcp.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.auth.ApiKeyAuth;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.data.auth.BasicAuth;
import io.nncdevel.utcp.data.variable.DotEnvVariableLoader;
import io.nncdevel.utcp.exception.UtcpSerializerValidationException;
import io.nncdevel.utcp.impl.CorePlugin;
import io.nncdevel.utcp.impl.InMemToolRepository;
import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.spi.CommunicationProtocol;
import io.nncdevel.utcp.spi.DefaultHttpClientFactory;
import io.nncdevel.utcp.spi.HttpClientFactory;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import io.nncdevel.utcp.testsupport.FakeProtocol;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class UtcpRegistryTest {

    private static final Serializer<BasicAuth> OTHER_BASIC = new Serializer<>() {
        @Override
        public BasicAuth fromMap(MapReader map) {
            return new BasicAuth("replaced", "replaced");
        }

        @Override
        public Map<String, Object> toMap(BasicAuth value, UtcpRegistry registry) {
            return Map.of();
        }
    };

    @Nested
    class Registration {

        @Test
        void duplicateAuthTypeIsRejectedWithoutReplace() {
            UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

            assertThatThrownBy(() -> registry.registerAuth(BasicAuth.TYPE, BasicAuth.class, OTHER_BASIC, false))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("auth type 'basic'")
                    .hasMessageContaining("replace = true");
        }

        @Test
        void duplicateAuthTypeIsReplacedWithReplace() {
            UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

            registry.registerAuth(BasicAuth.TYPE, BasicAuth.class, OTHER_BASIC, true);

            assertThat(registry.authFromMap(Map.of("auth_type", "basic", "username", "u", "password", "p")))
                    .isEqualTo(new BasicAuth("replaced", "replaced"));
        }

        @Test
        void installingTheSamePluginTwiceFails() {
            UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

            assertThatThrownBy(() -> registry.install(new CorePlugin())).isInstanceOf(IllegalStateException.class);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("io.nncdevel.utcp.registry.UtcpRegistryTest#registrationsOfEveryKind")
        void secondRegistrationOfATypeNameWithoutReplaceIsRejected(String kind, Consumer<UtcpRegistry> register) {
            UtcpRegistry registry = UtcpRegistry.empty();
            register.accept(registry);

            assertThatThrownBy(() -> register.accept(registry)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("'x'");
        }

        @Test
        void protocolTypeCannotBeBothSharedAndFactoryWithoutReplace() {
            UtcpRegistry registry = UtcpRegistry.empty();
            registry.registerCommunicationProtocol("a", new FakeProtocol(), false);
            registry.registerCommunicationProtocolFactory("b", FakeProtocol::new, false);

            assertThatThrownBy(() -> registry.registerCommunicationProtocolFactory("a", FakeProtocol::new, false))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("'a'");
            assertThatThrownBy(() -> registry.registerCommunicationProtocol("b", new FakeProtocol(), false))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("'b'");
        }

        @Test
        void replacingSharedProtocolWithFactoryRemovesTheSharedInstance() {
            UtcpRegistry registry = UtcpRegistry.empty();
            FakeProtocol shared = new FakeProtocol();
            registry.registerCommunicationProtocol("a", shared, false);
            Supplier<FakeProtocol> factory = FakeProtocol::new;

            registry.registerCommunicationProtocolFactory("a", factory, true);

            assertThat(registry.communicationProtocol("a")).isEmpty();
            assertThat(registry.communicationProtocolFactory("a")).containsSame(factory);
            assertThat(registry.communicationProtocolFactoryTypes()).containsExactly("a");
        }

        @Test
        void replacingFactoryWithSharedProtocolRemovesTheFactory() {
            UtcpRegistry registry = UtcpRegistry.empty();
            FakeProtocol shared = new FakeProtocol();
            registry.registerCommunicationProtocolFactory("a", FakeProtocol::new, false);

            registry.registerCommunicationProtocol("a", shared, true);

            assertThat(registry.communicationProtocol("a")).containsSame(shared);
            assertThat(registry.communicationProtocolFactory("a")).isEmpty();
        }

        @Test
        void typeListingsAreSortedAndCombined() {
            UtcpRegistry registry = TestCallTemplate.registry("zeta", "alpha");
            registry.registerCommunicationProtocol("http", new FakeProtocol(), false);
            registry.registerCommunicationProtocolFactory("mcp", FakeProtocol::new, false);
            registry.registerCommunicationProtocolFactory("cli", FakeProtocol::new, false);

            assertThat(registry.callTemplateTypes()).containsExactly("alpha", "zeta");
            assertThat(registry.communicationProtocolTypes()).containsExactly("cli", "http", "mcp");
            assertThat(registry.communicationProtocolFactoryTypes()).containsExactly("cli", "mcp");
        }

        @Test
        void nullTypeIsRejected() {
            UtcpRegistry registry = UtcpRegistry.empty();

            assertThatThrownBy(() -> registry.registerCommunicationProtocol(null, new FakeProtocol(), false))
                    .isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class Lookup {

        @Test
        void unknownTypeErrorListsRegisteredTypes() {
            UtcpRegistry registry = TestCallTemplate.registry("text", "http");

            assertThatThrownBy(() -> registry.callTemplateFromMap(Map.of("call_template_type", "grpc")))
                    .isInstanceOf(UtcpSerializerValidationException.class).hasMessage(
                            "call_template_type has the unknown value 'grpc'; registered values: [http, text]");
        }

        @Test
        void missingTypeFieldIsReported() {
            UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());

            assertThatThrownBy(() -> registry.authFromMap(Map.of("username", "u"))).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessage("auth_type is required");
        }

        @Test
        void unknownComponentTypeErrorListsRegisteredTypes() {
            UtcpRegistry registry = UtcpRegistry.empty();
            registry.registerToolRepository("in_memory", c -> null, false);

            assertThatThrownBy(() -> registry.createToolRepository(Map.of("tool_repository_type", "redis")))
                    .isInstanceOf(UtcpSerializerValidationException.class).hasMessage(
                            "tool_repository.tool_repository_type has the unknown value 'redis'; registered values:"
                                    + " [in_memory]");
            assertThatThrownBy(() -> registry.createToolSearchStrategy(Map.of())).hasMessage(
                    "tool_search_strategy.tool_search_strategy_type is required");
            assertThatThrownBy(() -> registry.createToolPostProcessor(Map.of("tool_post_processor_type", "x")))
                    .hasMessageStartingWith("post_processing.tool_post_processor_type has the unknown value 'x'");
        }

        @Test
        void componentFactoryReceivesTheConfiguration() {
            UtcpRegistry registry = UtcpRegistry.empty();
            ToolSearchStrategy strategy = (repository, query, limit, tags) -> List.of();
            registry.registerToolSearchStrategy("custom", config -> {
                assertThat(config.optDouble("weight", 0)).isEqualTo(2.5);
                assertThat(config.path()).isEqualTo("tool_search_strategy");
                return strategy;
            }, false);

            assertThat(registry.createToolSearchStrategy(Map.of("tool_search_strategy_type", "custom", "weight",
                    2.5))).isSameAs(strategy);
        }

        @Test
        void serializingAnUnregisteredTypeFails() {
            UtcpRegistry registry = UtcpRegistry.empty();
            Auth custom = () -> "custom";

            assertThatThrownBy(() -> registry.authToMap(custom)).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessage(
                            "No serializer is registered for auth_type 'custom'");
        }

        @Test
        void serializingAValueOfAnotherClassUnderARegisteredTypeFails() {
            UtcpRegistry registry = UtcpRegistry.of(new CorePlugin());
            Auth impostor = () -> ApiKeyAuth.TYPE;

            assertThatThrownBy(() -> registry.authToMap(impostor)).isInstanceOf(
                    UtcpSerializerValidationException.class).hasMessageContaining(ApiKeyAuth.class.getName());
        }

        @Test
        void sharedProtocolIsNotReturnedAsFactory() {
            UtcpRegistry registry = UtcpRegistry.empty();
            CommunicationProtocol protocol = new FakeProtocol();
            registry.registerCommunicationProtocol("http", protocol, false);

            assertThat(registry.communicationProtocol("http")).containsSame(protocol);
            assertThat(registry.communicationProtocolFactory("http")).isEmpty();
            assertThat(registry.communicationProtocol("ws")).isEmpty();
        }
    }

    @Nested
    class Discovery {

        @Test
        void defaultRegistryLoadsCorePluginThroughServiceLoader() {
            UtcpRegistry registry = UtcpRegistry.defaultRegistry();

            assertThat(registry.authFromMap(Map.of("auth_type", "basic", "username", "u", "password", "p")))
                    .isEqualTo(new BasicAuth("u", "p"));
            assertThat(registry.variableLoaderFromMap(Map.of("variable_loader_type", "dotenv", "env_file_path",
                    ".env"))).isEqualTo(new DotEnvVariableLoader(".env"));
        }

        @Test
        void defaultRegistryIsCreatedOnce() {
            assertThat(UtcpRegistry.defaultRegistry()).isSameAs(UtcpRegistry.defaultRegistry());
        }

        @Test
        void serviceLoaderRegistryIsANewInstance() {
            UtcpRegistry registry = UtcpRegistry.fromServiceLoader(UtcpRegistryTest.class.getClassLoader());

            assertThat(registry).isNotSameAs(UtcpRegistry.defaultRegistry());
            assertThat(registry.authFromMap(Map.of("auth_type", "api_key", "api_key", "k"))).isInstanceOf(
                    ApiKeyAuth.class);
        }

        @Test
        void builderHandsTheCollaboratorsToPlugins() {
            JsonCodec codec = JacksonJsonCodec.builder().maxNestingDepth(10).build();
            HttpClientFactory httpClients = DefaultHttpClientFactory.builder().connectTimeout(Duration.ofSeconds(3))
                    .build();
            List<Object> seen = new ArrayList<>();

            UtcpRegistry registry = UtcpRegistry.builder().jsonCodec(codec).httpClientFactory(httpClients).plugin(
                    r -> {
                        seen.add(r.jsonCodec());
                        seen.add(r.httpClientFactory());
                    }).plugins(UtcpRegistryTest.class.getClassLoader()).build();

            assertThat(registry.jsonCodec()).isSameAs(codec);
            assertThat(registry.httpClientFactory()).isSameAs(httpClients);
            assertThat(seen).containsExactly(codec, httpClients);
            assertThat(registry.authFromMap(Map.of("auth_type", "basic", "username", "u", "password", "p")))
                    .isEqualTo(new BasicAuth("u", "p"));
        }

        @Test
        void shortcutsUseTheDefaultCollaborators() {
            List<UtcpRegistry> shortcuts = List.of(UtcpRegistry.empty(), UtcpRegistry.of(), UtcpRegistry
                    .defaultRegistry(), UtcpRegistry.fromServiceLoader(UtcpRegistryTest.class.getClassLoader()));

            assertThat(shortcuts).extracting(UtcpRegistry::jsonCodec).hasOnlyElementsOfType(JacksonJsonCodec.class);
            assertThat(shortcuts).extracting(UtcpRegistry::httpClientFactory).hasOnlyElementsOfType(
                    DefaultHttpClientFactory.class);
        }

        @Test
        void builderRejectsNullCollaborators() {
            UtcpRegistry.Builder builder = UtcpRegistry.builder();

            assertThatThrownBy(() -> builder.jsonCodec(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> builder.httpClientFactory(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> builder.plugin(null)).isInstanceOf(NullPointerException.class);
        }

        @Test
        void emptyRegistryKnowsNoTypes() {
            UtcpRegistry registry = UtcpRegistry.empty();

            assertThat(registry.callTemplateTypes()).isEmpty();
            assertThat(registry.communicationProtocolTypes()).isEmpty();
            assertThatThrownBy(() -> registry.authFromMap(Map.of("auth_type", "basic"))).hasMessage(
                    "auth_type has the unknown value 'basic'; registered values: []");
        }
    }

    /** One registration of the type name {@code x} for each kind the registry holds. */
    static Stream<Arguments> registrationsOfEveryKind() {
        Consumer<UtcpRegistry> callTemplate = r -> r.registerCallTemplate("x", TestCallTemplate.class,
                TestCallTemplate.SERIALIZER, false);
        Consumer<UtcpRegistry> auth = r -> r.registerAuth("x", BasicAuth.class, OTHER_BASIC, false);
        Consumer<UtcpRegistry> variableLoader = r -> r.registerVariableLoader("x", DotEnvVariableLoader.class,
                new Serializer<>() {
                    @Override
                    public DotEnvVariableLoader fromMap(MapReader map) {
                        return new DotEnvVariableLoader("x");
                    }

                    @Override
                    public Map<String, Object> toMap(DotEnvVariableLoader value, UtcpRegistry registry) {
                        return Map.of();
                    }
                }, false);
        Consumer<UtcpRegistry> repository = r -> r.registerToolRepository("x", c -> new InMemToolRepository(), false);
        Consumer<UtcpRegistry> strategy = r -> r.registerToolSearchStrategy("x", c -> (repo, query, limit,
                tags) -> List.of(), false);
        Consumer<UtcpRegistry> processor = r -> r.registerToolPostProcessor("x", c -> (caller, tool, manual,
                result) -> result, false);
        Consumer<UtcpRegistry> sharedProtocol = r -> r.registerCommunicationProtocol("x", new FakeProtocol(), false);
        Consumer<UtcpRegistry> protocolFactory = r -> r.registerCommunicationProtocolFactory("x", FakeProtocol::new,
                false);
        return Stream.of(Arguments.of("call template", callTemplate), Arguments.of("auth", auth), Arguments.of(
                "variable loader", variableLoader), Arguments.of("tool repository", repository),
                Arguments.of(
                        "search strategy", strategy),
                Arguments.of("post-processor", processor), Arguments.of(
                        "shared protocol", sharedProtocol),
                Arguments.of("protocol factory", protocolFactory));
    }
}
