package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.data.CallTemplate;
import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.auth.Auth;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.spi.VariableSubstitutor;
import io.nncdevel.utcp.testsupport.FakeProtocol;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Variable substitution of call templates whose type declares literal fields. */
class LiteralFieldSubstitutionTest {

    /** Converts {@link TestCallTemplate} and declares {@code url} literal. */
    private static final Serializer<TestCallTemplate> LITERAL_URL = new Serializer<>() {
        @Override
        public TestCallTemplate fromMap(MapReader map) {
            return TestCallTemplate.SERIALIZER.fromMap(map);
        }

        @Override
        public Map<String, Object> toMap(TestCallTemplate value, UtcpRegistry registry) {
            return TestCallTemplate.SERIALIZER.toMap(value, registry);
        }

        @Override
        public List<String> literalFieldPaths() {
            return List.of("url");
        }
    };

    private final FakeProtocol protocol = new FakeProtocol();
    private final UtcpRegistry registry = registry();

    private UtcpRegistry registry() {
        UtcpRegistry r = TestCallTemplate.registry("test");
        r.registerCallTemplate("literal", TestCallTemplate.class, LITERAL_URL, false);
        r.registerCommunicationProtocol("literal", protocol, false);
        return r;
    }

    private UtcpClientImpl client() {
        UtcpClientConfig config = registry.configFromMap(Map.of("variables", Map.of("shell__tools_NAME", "x")));
        return UtcpClientImpl.create(Path.of("/project"), config, registry, new DefaultVariableSubstitutor(
                name -> null));
    }

    private static TestCallTemplate literal(String name, String url) {
        return new TestCallTemplate(name, "literal", null, null, url);
    }

    @Test
    void registryReportsTheDeclaredPaths() {
        assertThat(registry.callTemplateLiteralFieldPaths("literal")).containsExactly("url");
        assertThat(registry.callTemplateLiteralFieldPaths("test")).isEmpty();
        assertThat(registry.callTemplateLiteralFieldPaths("unknown")).isEmpty();
    }

    @Test
    void literalFieldsOfManualAndToolCallTemplatesAreNotSubstituted() {
        protocol.manual("shell_tools", tool("t", "", List.of(), literal("call", "echo $CMD_0_OUTPUT ${HOME}")));
        protocol.onCall(call -> "ok");
        UtcpClientImpl client = client();

        assertThat(client.registerManual(literal("shell_tools", "list $UNDEFINED")).success()).isTrue();
        assertThat(client.callTool("shell_tools.t", Map.of())).isEqualTo("ok");

        assertThat(((TestCallTemplate) protocol.registered.get(0)).url()).isEqualTo("list $UNDEFINED");
        assertThat(((TestCallTemplate) protocol.calls.get(0).toolCallTemplate()).url()).isEqualTo(
                "echo $CMD_0_OUTPUT ${HOME}");
    }

    @Test
    void otherFieldsAreStillSubstituted() {
        protocol.manual("shell_tools", tool("t", "", List.of(), literal("$NAME", "echo $X")));
        protocol.onCall(call -> "ok");
        UtcpClientImpl client = client();

        client.registerManual(literal("shell_tools", "list"));
        client.callTool("shell_tools.t", Map.of());

        assertThat(protocol.calls.get(0).toolCallTemplate().name()).isEqualTo("x");
    }

    @Test
    void literalFieldsAreNotReportedAsRequiredVariables() {
        protocol.manual("shell_tools", tool("t", "", List.of(), literal("$NAME", "echo $CMD_0_OUTPUT")));
        UtcpClientImpl client = client();

        assertThat(client.getRequiredVariablesForManualAndTools(literal("shell_tools", "list $UNDEFINED")))
                .containsExactly("shell__tools_NAME");
        client.registerManual(literal("shell_tools", "list"));
        assertThat(client.getRequiredVariablesForRegisteredTool("shell_tools.t")).containsExactly(
                "shell__tools_NAME");
    }

    @Test
    void literalFieldsOnObjectAndArrayPathsKeepTheirTextWhileTheOtherFieldsAreSubstituted() {
        protocol.manual("m");
        UtcpClientImpl client = shellClient(new DefaultVariableSubstitutor(name -> null));

        client.registerManual(shell(Map.of("commands", List.of(Map.of("command", "echo $A", "flag", "$B"), Map.of(
                "command", "ls")), "script", "$C", "nested", Map.of("inner", "$D", "other", "$E"), "url", "$F")));

        assertThat(((ShellCallTemplate) protocol.registered.get(0)).fields()).isEqualTo(Map.of("commands", List.of(
                Map.of("command", "echo $A", "flag", "b"), Map.of("command", "ls")), "script", "$C", "nested", Map.of(
                        "inner", "$D", "other", "e"), "url", "f"));
    }

    @Test
    void literalPathThatEndsInAnArrayKeepsTheWholeArray() {
        protocol.manual("m");
        UtcpClientImpl client = shellClient(new DefaultVariableSubstitutor(name -> null));

        client.registerManual(shell(Map.of("list", List.of("$A", "$B"))));

        assertThat(((ShellCallTemplate) protocol.registered.get(0)).fields()).isEqualTo(Map.of("list", List.of("$A",
                "$B")));
    }

    @Test
    void literalPathsThatDoNotMatchTheShapeOfTheTemplateLeaveItsFieldsToSubstitution() {
        protocol.manual("m");
        UtcpClientImpl client = shellClient(new DefaultVariableSubstitutor(name -> null));

        client.registerManual(shell(Map.of("commands", "not an array $B", "nested", "not an object $E", "list",
                "not an array $F")));

        assertThat(((ShellCallTemplate) protocol.registered.get(0)).fields()).isEqualTo(Map.of("commands",
                "not an array b", "nested", "not an object e", "list", "not an array f"));
    }

    @Test
    void substitutorThatChangesTheLengthOfALiteralArrayIsRejected() {
        protocol.manual("m");
        UtcpClientImpl client = shellClient(new ShorteningSubstitutor());

        assertThatThrownBy(() -> client.registerManual(shell(Map.of("commands", List.of(Map.of("command", "a"), Map
                .of("command", "b")))))).isInstanceOf(IllegalStateException.class).hasMessageContaining("'commands'");
    }

    private UtcpClientImpl shellClient(VariableSubstitutor substitutor) {
        UtcpRegistry r = TestCallTemplate.registry();
        r.registerCallTemplate("shell", ShellCallTemplate.class, ShellCallTemplate.SERIALIZER, false);
        r.registerCommunicationProtocol("shell", protocol, false);
        UtcpClientConfig config = UtcpClientConfig.builder().variable("m_B", "b").variable("m_E", "e").variable("m_F",
                "f").build();
        return UtcpClientImpl.create(Path.of("/project"), config, r, substitutor);
    }

    private static ShellCallTemplate shell(Map<String, Object> fields) {
        return new ShellCallTemplate("m", "shell", fields);
    }

    /**
     * A call template with free-form fields whose type declares literal fields on a nested object, on objects inside
     * an array, at the top level, and on a whole array.
     */
    private record ShellCallTemplate(String name, String callTemplateType, Map<String, Object> fields)
            implements CallTemplate {

        static final Serializer<ShellCallTemplate> SERIALIZER = new Serializer<>() {
            @Override
            public ShellCallTemplate fromMap(MapReader map) {
                Map<String, Object> fields = new LinkedHashMap<>(map.raw());
                fields.remove("name");
                fields.remove("call_template_type");
                return new ShellCallTemplate(map.callTemplateName(), map.requireString("call_template_type"), fields);
            }

            @Override
            public Map<String, Object> toMap(ShellCallTemplate value, UtcpRegistry registry) {
                Map<String, Object> map = registry.callTemplateBaseMap(value);
                map.putAll(value.fields());
                return map;
            }

            @Override
            public List<String> literalFieldPaths() {
                return List.of("commands[].command", "script", "nested.inner", "list[]");
            }
        };

        @Override
        public @Nullable Auth auth() {
            return null;
        }

        @Override
        public @Nullable List<String> allowedCommunicationProtocols() {
            return null;
        }
    }

    /** Returns every object with a one-element {@code commands} array, as a faulty substitutor might. */
    private static final class ShorteningSubstitutor implements VariableSubstitutor {

        @Override
        public @Nullable Object substitute(@Nullable Object value, UtcpClientConfig config,
                @Nullable String variableNamespace) {
            Map<String, Object> shortened = new LinkedHashMap<>();
            ((Map<?, ?>) Objects.requireNonNull(value)).forEach((k, v) -> shortened.put(String.valueOf(k), v));
            shortened.put("commands", List.of(Map.of()));
            return shortened;
        }

        @Override
        public List<String> findRequiredVariables(@Nullable Object value, @Nullable String variableNamespace) {
            return List.of();
        }
    }
}
