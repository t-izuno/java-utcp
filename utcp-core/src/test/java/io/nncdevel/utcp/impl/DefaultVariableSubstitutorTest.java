package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.nncdevel.utcp.data.UtcpClientConfig;
import io.nncdevel.utcp.data.variable.VariableLoader;
import io.nncdevel.utcp.exception.UtcpVariableNotFoundException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DefaultVariableSubstitutorTest {

    /** The reference grammar as a regular expression; the hand-written scanner must find exactly what it finds. */
    private static final Pattern ORACLE = Pattern.compile("\\$\\{([a-zA-Z0-9_]+)\\}|\\$([a-zA-Z0-9_]+)");

    private static VariableLoader loader(Map<String, String> values, List<String> lookups) {
        return new VariableLoader() {
            @Override
            public String variableLoaderType() {
                return "map";
            }

            @Override
            public String get(String key) {
                lookups.add(key);
                return values.get(key);
            }
        };
    }

    private final DefaultVariableSubstitutor substitutor = new DefaultVariableSubstitutor(Map.of("ENV_ONLY",
            "from-env", "weather_ENV", "env-namespaced")::get);

    @Test
    void replacesBothSyntaxesInsideStrings() {
        UtcpClientConfig config = UtcpClientConfig.builder().variable("HOST", "api.example.com").variable("PORT",
                "8443").build();

        Object result = substitutor.substitute("https://${HOST}:$PORT/v1", config, null);

        assertThat(result).isEqualTo("https://api.example.com:8443/v1");
    }

    @Test
    void namespacedLookupDoublesUnderscoresOfTheManualName() {
        UtcpClientConfig config = UtcpClientConfig.builder().variable("weather__api_API_KEY", "k").variable(
                "API_KEY", "global").build();

        assertThat(substitutor.substitute("${API_KEY}", config, "weather_api")).isEqualTo("k");
        assertThat(substitutor.findRequiredVariables("$API_KEY", "weather_api")).containsExactly(
                "weather__api_API_KEY");
    }

    @Test
    void namespacedLookupDoesNotFallBackToTheBareName() {
        UtcpClientConfig config = UtcpClientConfig.builder().variable("API_KEY", "global").build();

        assertThatThrownBy(() -> substitutor.substitute("${API_KEY}", config, "weather")).isInstanceOf(
                UtcpVariableNotFoundException.class).extracting(
                        e -> ((UtcpVariableNotFoundException) e)
                                .variableName())
                .isEqualTo("weather_API_KEY");
    }

    @Test
    void walksMapsAndListsAndLeavesKeysAndOtherValues() {
        UtcpClientConfig config = UtcpClientConfig.builder().variable("m_A", "1").build();
        Map<String, Object> input = Map.of("$A", "x-${A}", "n", 5, "list", Arrays.asList("$A", null, true, List.of(
                "${A}")));

        Object result = substitutor.substitute(input, config, "m");

        assertThat(result).isEqualTo(Map.of("$A", "x-1", "n", 5, "list", Arrays.asList("1", null, true, List.of(
                "1"))));
        assertThat(input.get("$A")).as("input is not modified").isEqualTo("x-${A}");
    }

    @Test
    void stringsContainingRefAreLeftUntouched() {
        String ref = "{\"$ref\": \"#/components/schemas/${NAME}\"}";

        assertThat(substitutor.substitute(ref, UtcpClientConfig.defaults(), null)).isEqualTo(ref);
        assertThat(substitutor.findRequiredVariables(List.of(ref, "$OTHER"), null)).containsExactly("OTHER");
    }

    @Test
    void lookupOrderIsVariablesThenLoadersInOrderThenEnvironment() {
        List<String> lookups = new ArrayList<>();
        UtcpClientConfig config = UtcpClientConfig.builder().variable("A", "config").loadVariablesFrom(loader(Map.of(
                "A", "first", "B", "first"), lookups)).loadVariablesFrom(loader(Map.of("B", "second", "C", "second"),
                        lookups))
                .build();

        assertThat(substitutor.substitute("$A", config, null)).isEqualTo("config");
        assertThat(lookups).isEmpty();
        assertThat(substitutor.substitute("$B", config, null)).isEqualTo("first");
        assertThat(substitutor.substitute("$C", config, null)).isEqualTo("second");
        assertThat(substitutor.substitute("$ENV_ONLY", config, null)).isEqualTo("from-env");
        assertThat(substitutor.substitute("$ENV", config, "weather")).isEqualTo("env-namespaced");
    }

    @Test
    void missingVariableIsReportedWithItsQualifiedName() {
        assertThatThrownBy(() -> substitutor.substitute(List.of("${MISSING}"), UtcpClientConfig.defaults(), "a_b"))
                .isInstanceOf(UtcpVariableNotFoundException.class).hasMessageContaining("'a__b_MISSING'");
    }

    @Test
    void substitutedValuesAreNotScannedAgain() {
        UtcpClientConfig config = UtcpClientConfig.builder().variable("A", "$B \\1 ${C}").build();

        assertThat(substitutor.substitute("[$A]", config, null)).isEqualTo("[$B \\1 ${C}]");
    }

    @Test
    void textWithoutReferencesAndLoneDollarsIsUnchanged() {
        assertThat(substitutor.substitute("price: $ 5, ${not closed", UtcpClientConfig.defaults(), null)).isEqualTo(
                "price: $ 5, ${not closed");
        assertThat(substitutor.substitute(null, UtcpClientConfig.defaults(), null)).isNull();
    }

    @Test
    void findRequiredVariablesInANestedObjectListsQualifiedNamesInDocumentOrderOnce() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("url", "https://${HOST}/api/$HOST");
        input.put("auth", Map.of("key", "$API_KEY"));
        input.put("n", 1);

        assertThat(substitutor.findRequiredVariables(input, "web_api")).containsExactly("web__api_HOST",
                "web__api_API_KEY");
    }

    @Test
    void findRequiredVariablesInAListKeepsTheOrderOfFirstOccurrence() {
        assertThat(substitutor.findRequiredVariables(List.of("$B", "$A", "$B"), null)).containsExactly("B", "A");
    }

    @Test
    void findRequiredVariablesOfANumberIsEmpty() {
        assertThat(substitutor.findRequiredVariables(42, null)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "$", "$$", "a", "$a", "${a}", "${", "${}", "${a", "${a-b}", "$-", "$a$b", "${a}${b}",
            "$a${b}", "${a}b", "$$a", "$${a}", "x$A_1.y", "${A_1}}", "{a}", "$ä", "${ä}", "$aä", "a$", "${a}$", "$_",
            "${_}", "$9", "$ {a}", "${ a}", "$a}", "${{a}}", "prefix ${HOST}:${PORT}/path"})
    void substituteReplacesExactlyTheReferencesOfTheReferenceGrammar(String text) {
        DefaultVariableSubstitutor bracketing = new DefaultVariableSubstitutor(name -> "<" + name + ">");

        assertThat(bracketing.substitute(text, UtcpClientConfig.defaults(), null)).isEqualTo(substitutedByOracle(
                text));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"a|true", "z|true", "A|true", "Z|true", "0|true", "9|true", "_|true",
            "-|false", "{|false", "}|false", "`|false", "@|false", "[|false", "/|false", ":|false", "ä|false",
            "١|false", "' '|false"})
    void findRequiredVariablesAcceptsOnlyAsciiLettersDigitsAndUnderscoreInNames(char c, boolean partOfName) {
        String expected = partOfName ? "x" + c : "x";

        assertThat(substitutor.findRequiredVariables("$x" + c, null)).containsExactly(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"$ref|true", "{\"$ref\": \"#/a\"}|true", "$ref/x|true",
            "$refresh_token|false", "${refresh}|false", "$ref1|false", "$ref_|false", "$refA $ref|true", "''|false",
            "$re|false", "$ref١|true", "x$ref|true"})
    void isSchemaReferenceTreatsRefAsAKeywordOnlyWithoutAFollowingNameCharacter(String text, boolean expected) {
        assertThat(DefaultVariableSubstitutor.isSchemaReference(text)).isEqualTo(expected);
    }

    @Test
    void defaultConstructorReadsTheProcessEnvironment() {
        String path = System.getenv("PATH");
        assumeTrue(path != null, "PATH is set in the test environment");

        Object result = new DefaultVariableSubstitutor().substitute("$PATH", UtcpClientConfig.defaults(), null);

        assertThat(result).isEqualTo(path);
    }

    @Test
    void defaultConstructorReportsVariablesMissingFromTheProcessEnvironment() {
        DefaultVariableSubstitutor real = new DefaultVariableSubstitutor();

        assertThatThrownBy(() -> real.substitute("$UTCP_TEST_SURELY_UNDEFINED_VARIABLE", UtcpClientConfig
                .defaults(), null)).isInstanceOf(UtcpVariableNotFoundException.class);
    }

    /** Replaces references the way the grammar states them as a regular expression, the oracle of the scanner. */
    private static String substitutedByOracle(String text) {
        return ORACLE.matcher(text).replaceAll(m -> Matcher.quoteReplacement("<" + Objects.requireNonNullElseGet(m
                .group(1), () -> m.group(2)) + ">"));
    }
}
