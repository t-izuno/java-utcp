package io.nncdevel.utcp.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ManualNamesTest {

    /**
     * The rule as the design states it, {@code [^\p{L}\p{N}_]} to {@code _}; the scanner must agree with it on every
     * code point.
     */
    private static final Pattern ORACLE = Pattern.compile("[^\\p{L}\\p{N}_]");

    private static String normalizedByOracle(String name) {
        return ORACLE.matcher(name).replaceAll("_");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"天気-api_2 v|天気_api_2_v", "ok_name|ok_name", "a.b/c@d|a_b_c_d", "Ⅻ½١|Ⅻ½١",
            "é|é"})
    void normalizeKeepsLettersNumbersAndUnderscoresAndReplacesTheRest(String name, String expected) {
        assertThat(ManualNames.normalize(name)).isEqualTo(expected);
    }

    @Test
    void normalizeReplacesACombiningMarkWithAnUnderscore() {
        assertThat(ManualNames.normalize("é")).isEqualTo("e_");
    }

    @Test
    void normalizeOfTheEmptyNameIsEmpty() {
        assertThat(ManualNames.normalize("")).isEmpty();
    }

    @Test
    void normalizeAgreesWithTheDesignRuleOnEveryCodePoint() {
        List<Integer> mismatches = IntStream.rangeClosed(Character.MIN_CODE_POINT, Character.MAX_CODE_POINT).filter(
                c -> !ManualNames.normalize(Character.toString(c)).equals(normalizedByOracle(Character.toString(c))))
                .boxed()
                .toList();

        assertThat(mismatches).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "_", "-", "weather_api", "weather-api", "a.b c", " lead", "trail ", "天気", "𝐀",
            "\uD800", "a\uDC00b", "--", "a/b\\c"})
    void normalizeAgreesWithTheDesignRuleOnMixedNames(String name) {
        assertThat(ManualNames.normalize(name)).isEqualTo(normalizedByOracle(name));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"a|true", "_|true", "5|true", "-|false", "' '|false"})
    void isKeptAcceptsOnlyLettersNumbersAndUnderscores(char c, boolean expected) {
        assertThat(ManualNames.isKept(c)).isEqualTo(expected);
    }
}
