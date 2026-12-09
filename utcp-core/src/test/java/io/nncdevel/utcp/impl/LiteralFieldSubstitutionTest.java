package io.nncdevel.utcp.impl;

import static io.nncdevel.utcp.testsupport.TestTools.tool;
import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.registry.MapReader;
import io.nncdevel.utcp.registry.Serializer;
import io.nncdevel.utcp.registry.UtcpRegistry;
import io.nncdevel.utcp.testsupport.FakeProtocol;
import io.nncdevel.utcp.testsupport.TestCallTemplate;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
}
