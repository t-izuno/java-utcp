package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class MessageTemplateTest {

    private final JsonCodec codec = UtcpRegistry.builder().build().jsonCodec();

    private final MessageTemplate template = new MessageTemplate(codec);

    @Test
    void render_withoutTemplate_sendsTheDefaultArgumentsAsJson() {
        String message = template.render(null, Map.of("ignored", 1), Map.of("q", "x"));

        assertThat(codec.parseJson(message)).isEqualTo(Map.of("q", "x"));
    }

    @Test
    void render_withObjectTemplate_substitutesNestedValuesAndStringifiesNonStrings() {
        Map<String, Object> message = Map.of("type", "request",
                "params", Map.of("q", "UTCP_ARG_q_UTCP_ARG", "list", List.of("UTCP_ARG_n_UTCP_ARG", 7)));

        String rendered = template.render(message, Map.of("q", "a\"b", "n", Map.of("id", 1)), Map.of());

        assertThat(codec.parseJson(rendered)).isEqualTo(Map.of("type", "request",
                "params", Map.of("q", "a\"b", "list", List.of("{\"id\":1}", 7))));
    }

    @Test
    void render_withTextTemplate_substitutesRawValuesAndKeepsUnknownPlaceholders() {
        String rendered = template.render("CMD:UTCP_ARG_c_UTCP_ARG;N:UTCP_ARG_n_UTCP_ARG;X:UTCP_ARG_missing_UTCP_ARG",
                Map.of("c", "go \"now\"", "n", 25), Map.of());

        assertThat(rendered).isEqualTo("CMD:go \"now\";N:25;X:UTCP_ARG_missing_UTCP_ARG");
    }

    @Test
    void render_withJsonShapedTextTemplate_escapesStringsSoNoFieldCanBeInjected() {
        String rendered = template.render("  {\"q\": \"UTCP_ARG_q_UTCP_ARG\"}",
                Map.of("q", "x\",\"admin\":true,\"y\":\""), Map.of());

        assertThat(codec.parseJson(rendered)).isEqualTo(Map.of("q", "x\",\"admin\":true,\"y\":\""));
    }

    @Test
    void render_withPlaceholderInsideAValue_doesNotSubstituteItAgain() {
        String rendered = template.render("A=UTCP_ARG_a_UTCP_ARG", Map.of("a", "UTCP_ARG_b_UTCP_ARG", "b", "secret"),
                Map.of());

        assertThat(rendered).isEqualTo("A=UTCP_ARG_b_UTCP_ARG");
    }

    @Test
    void render_withNullArgument_writesJsonNull() {
        HashMap<String, @Nullable Object> args = new HashMap<>();
        args.put("v", null);

        assertThat(template.render("v=UTCP_ARG_v_UTCP_ARG", args, Map.of())).isEqualTo("v=null");
    }
}
