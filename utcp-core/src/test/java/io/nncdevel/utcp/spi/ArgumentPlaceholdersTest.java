package io.nncdevel.utcp.spi;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.json.JacksonJsonCodec;
import io.nncdevel.utcp.json.JsonCodec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class ArgumentPlaceholdersTest {

    /**
     * An independent statement of the placeholder grammar: the shortest non-empty name without a line terminator
     * ({@code .} matches no line terminator). The scanner must agree with it on every input below.
     */
    private static final Pattern ORACLE = Pattern.compile("UTCP_ARG_(.+?)_UTCP_ARG");

    private static final Map<String, String> ARGS = Map.of("a", "A", "b", "B", "ä", "Ä", "x y", "S", "_", "U");

    private final JsonCodec codec = JacksonJsonCodec.create();

    @Test
    void replaceInTextWithPlainTemplateInsertsStringsRawAndOtherValuesAsJsonAndKeepsUnknownPlaceholders() {
        String text = ArgumentPlaceholders.replaceInText(
                "CMD:UTCP_ARG_c_UTCP_ARG;N:UTCP_ARG_n_UTCP_ARG;X:UTCP_ARG_missing_UTCP_ARG",
                Map.of("c", "go \"now\"", "n", 25), codec);

        assertThat(text).isEqualTo("CMD:go \"now\";N:25;X:UTCP_ARG_missing_UTCP_ARG");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"q\": \"UTCP_ARG_q_UTCP_ARG\"}", "  {\"q\": \"UTCP_ARG_q_UTCP_ARG\"}",
            "\n[\"UTCP_ARG_q_UTCP_ARG\"]"})
    void replaceInTextWithJsonShapedTemplateEscapesStringsSoThatNoFieldCanBeAdded(String template) {
        String text = ArgumentPlaceholders.replaceInText(template, Map.of("q", "x\",\"admin\":true,\"y\":\""), codec);

        assertThat(text).contains("x\\\",\\\"admin\\\":true,\\\"y\\\":\\\"");
    }

    @Test
    void replaceInTextWithBlankTemplateReturnsItUnchanged() {
        assertThat(ArgumentPlaceholders.replaceInText("   ", ARGS, codec)).isEqualTo("   ");
    }

    @Test
    void replaceInTextWithPlaceholderInsideAnArgumentDoesNotReplaceItAgain() {
        String text = ArgumentPlaceholders.replaceInText("A=UTCP_ARG_a_UTCP_ARG", Map.of("a", "UTCP_ARG_b_UTCP_ARG",
                "b", "secret"), codec);

        assertThat(text).isEqualTo("A=UTCP_ARG_b_UTCP_ARG");
    }

    @Test
    void replaceInTextWithNullArgumentInsertsJsonNull() {
        Map<String, @Nullable Object> args = new HashMap<>();
        args.put("v", null);

        assertThat(ArgumentPlaceholders.replaceInText("v=UTCP_ARG_v_UTCP_ARG", args, codec)).isEqualTo("v=null");
    }

    @ParameterizedTest(name = "[{index}] ''{0}'' -> ''{1}''")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {"\"\"|\"\"", "U|U", "UTCP_ARG_|UTCP_ARG_",
            "UTCP_ARG_a|UTCP_ARG_a", "UTCP_ARG_a_UTCP_AR|UTCP_ARG_a_UTCP_AR", "UTCP_ARG__UTCP_ARG|UTCP_ARG__UTCP_ARG",
            "UTCP_ARG___UTCP_ARG|U", "UTCP_ARG_a_UTCP_ARG|A", "xUTCP_ARG_a_UTCP_ARGy|xAy",
            "UTCP_ARG_a_UTCP_ARGUTCP_ARG_b_UTCP_ARG|AB", "UTCP_ARG_a_UTCP_ARG_UTCP_ARG|A_UTCP_ARG",
            "UTCP_ARG_UTCP_ARG_a_UTCP_ARG|UTCP_ARG_UTCP_ARG_a_UTCP_ARG", "UTCP_ARG_ä_UTCP_ARG|Ä",
            "UTCP_ARG_x y_UTCP_ARG|S",
            "UTCP_ARG_missing_UTCP_ARG|UTCP_ARG_missing_UTCP_ARG", "UTCP_ARG_a_UTCP_ARG UTCP_ARG_|A UTCP_ARG_"})
    void replaceInTextReplacesPlaceholdersWithTheShortestNonEmptyName(String template, String expected) {
        String text = ArgumentPlaceholders.replaceInText(template, ARGS, codec);

        assertThat(text).isEqualTo(expected).isEqualTo(replacedByOracle(template));
    }

    @ParameterizedTest
    @MethodSource("templatesWithALineTerminatorInAName")
    void replaceInTextKeepsAPlaceholderWhoseNameHasALineTerminator(String template) {
        assertThat(ArgumentPlaceholders.replaceInText(template, ARGS, codec)).isEqualTo(replacedByOracle(template));
    }

    @Test
    void replaceInJsonValueReplacesNestedStringsWithoutEscapingAndInsertsOtherValuesAsJsonText() {
        Map<String, Object> template = Map.of("type", "request", "params", Map.of("q", "UTCP_ARG_q_UTCP_ARG", "list",
                List.of("UTCP_ARG_n_UTCP_ARG", 7)));

        Object replaced = ArgumentPlaceholders.replaceInJsonValue(template, Map.of("q", "a\"b", "n", Map.of("id", 1)),
                codec);

        assertThat(replaced).isEqualTo(Map.of("type", "request", "params", Map.of("q", "a\"b", "list", List.of(
                "{\"id\":1}", 7))));
    }

    @Test
    void replaceInJsonValueWithJsonShapedStringDoesNotEscapeBecauseTheWriterEscapesLater() {
        assertThat(ArgumentPlaceholders.replaceInJsonValue("{UTCP_ARG_q_UTCP_ARG}", Map.of("q", "\""), codec))
                .isEqualTo("{\"}");
    }

    @Test
    void replaceInJsonValueReturnsNullTemplateAsNull() {
        assertThat(ArgumentPlaceholders.replaceInJsonValue(null, ARGS, codec)).isNull();
    }

    private static String replacedByOracle(String text) {
        return ORACLE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(ARGS.getOrDefault(m.group(1), m
                .group())));
    }

    static Stream<String> templatesWithALineTerminatorInAName() {
        String nextLine = Character.toString(0x85);
        String lineSeparator = Character.toString(0x2028);
        String paragraphSeparator = Character.toString(0x2029);
        return Stream.of("UTCP_ARG_a\nb_UTCP_ARG", "UTCP_ARG_a\r_UTCP_ARG", "UTCP_ARG_" + nextLine + "_UTCP_ARG",
                "UTCP_ARG_a" + lineSeparator + "_UTCP_ARG", "UTCP_ARG_" + paragraphSeparator + "a_UTCP_ARG",
                "UTCP_ARG_\nUTCP_ARG_a_UTCP_ARG", "UTCP_ARG_a\tb_UTCP_ARG");
    }
}
