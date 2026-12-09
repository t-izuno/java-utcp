package io.nncdevel.utcp.websocket;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.json.JsonCodec;
import io.nncdevel.utcp.registry.UtcpRegistry;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class MessageTemplateTest {

    /** The pattern the scanner replaces; kept here as the reference for its behavior. */
    private static final Pattern REFERENCE = Pattern.compile("UTCP_ARG_(.+?)_UTCP_ARG");

    private static final Map<String, String> ARGS = Map.of("a", "A", "b", "B", "ä", "Ä", "x y", "S", "_", "U");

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

    @ParameterizedTest(name = "[{index}] ''{0}'' -> ''{1}''")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "\"\"|\"\"",
            "U|U",
            "UTCP_ARG_|UTCP_ARG_",
            "UTCP_ARG_a|UTCP_ARG_a",
            "UTCP_ARG_a_UTCP_AR|UTCP_ARG_a_UTCP_AR",
            "UTCP_ARG__UTCP_ARG|UTCP_ARG__UTCP_ARG",
            "UTCP_ARG___UTCP_ARG|U",
            "UTCP_ARG_a_UTCP_ARG|A",
            "xUTCP_ARG_a_UTCP_ARGy|xAy",
            "UTCP_ARG_a_UTCP_ARG" + "UTCP_ARG_b_UTCP_ARG|AB",
            "UTCP_ARG_a_UTCP_ARG_UTCP_ARG|A_UTCP_ARG",
            "UTCP_ARG_UTCP_ARG_a_UTCP_ARG|UTCP_ARG_UTCP_ARG_a_UTCP_ARG",
            "UTCP_ARG_ä_UTCP_ARG|Ä",
            "UTCP_ARG_x y_UTCP_ARG|S",
            "UTCP_ARG_missing_UTCP_ARG|UTCP_ARG_missing_UTCP_ARG",
            "UTCP_ARG_a_UTCP_ARG UTCP_ARG_|A UTCP_ARG_",
    })
    void render_withTextTemplate_replacesTheShortestNamedPlaceholders(String text, String expected) {
        String rendered = template.render(text, ARGS, Map.of());

        assertThat(rendered).isEqualTo(expected).isEqualTo(reference(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"UTCP_ARG_a\nb_UTCP_ARG", "UTCP_ARG_a\r_UTCP_ARG", "UTCP_ARG_\u0085_UTCP_ARG",
            "UTCP_ARG_a\u2028_UTCP_ARG", "UTCP_ARG_\u2029a_UTCP_ARG", "UTCP_ARG_\nUTCP_ARG_a_UTCP_ARG",
            "UTCP_ARG_a\tb_UTCP_ARG"})
    void render_withLineTerminatorInAName_keepsThatPlaceholderAsText(String text) {
        assertThat(template.render(text, ARGS, Map.of())).isEqualTo(reference(text));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"UTCP_ARG_a_UTCP_ARG|0|19", "xxUTCP_ARG_a_UTCP_ARG|2|21",
            "UTCP_ARG__UTCP_ARG|0|-1", "UTCP_ARG_|0|-1", "UTCP_ARG_ab|0|-1"})
    void placeholderEnd_returnsTheIndexAfterTheSuffix(String text, int start, int expected) {
        assertThat(MessageTemplate.placeholderEnd(text, start)).isEqualTo(expected);
    }

    private static String reference(String text) {
        return REFERENCE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(ARGS.getOrDefault(m.group(1),
                m.group())));
    }
}
