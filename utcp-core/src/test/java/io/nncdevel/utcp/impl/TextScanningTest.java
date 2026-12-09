package io.nncdevel.utcp.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the hand-written scanners of the impl package against the regular expressions they replace, which stay here as
 * the reference for the expected behavior.
 */
class TextScanningTest {

    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern WORD_CHARACTER = Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern NON_NAME_CHARACTER = Pattern.compile("[^\\p{L}\\p{N}_]");

    private static Set<String> wordsByPattern(String text) {
        Set<String> words = new LinkedHashSet<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find()) {
            words.add(matcher.group());
        }
        return words;
    }

    private static IntStream allCodePoints() {
        return IntStream.rangeClosed(Character.MIN_CODE_POINT, Character.MAX_CODE_POINT);
    }

    private static String normalizedByPattern(String name) {
        return NON_NAME_CHARACTER.matcher(name).replaceAll("_");
    }

    @Test
    void wordCodePointsAreThoseOfTheUnicodeWordClass() {
        List<Integer> mismatches = allCodePoints().filter(c -> TagAndDescriptionWordMatchStrategy
                .isWordCodePoint(c) != WORD_CHARACTER.matcher(Character.toString(c)).matches()).boxed().toList();

        assertThat(mismatches).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", " ", "a b", " a", "a ", "  a  b  ", "a-b", "a_b", "get weather", "a a", "ä ö",
            "café", "é", "数字123", "١٢٣", "a‍b", "𝐀x", "x𝐀", "\uD800", "a\uD800b", "-",
            "--", "a--b", "Ⅻ", "½"})
    void wordsAreTheRunsOfWordCodePoints(String text) {
        assertThat(TagAndDescriptionWordMatchStrategy.words(text)).containsExactlyElementsOf(wordsByPattern(text));
    }

    @Test
    void everyCodePointIsNormalizedLikeTheReplacedPattern() {
        List<Integer> mismatches = allCodePoints().filter(c -> !UtcpClientImpl.normalizeManualName(Character.toString(
                c)).equals(normalizedByPattern(Character.toString(c)))).boxed().toList();

        assertThat(mismatches).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "_", "-", "weather_api", "weather-api", "a.b c", " lead", "trail ", "天気", "Ⅻ½١",
            "é", "𝐀", "\uD800", "a\uDC00b", "--", "a/b\\c"})
    void manualNamesAreNormalizedLikeTheReplacedPattern(String name) {
        assertThat(UtcpClientImpl.normalizeManualName(name)).isEqualTo(normalizedByPattern(name));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ".", "a", "a.b", ".a", "a.", "a..b", "..", "a.b.c", "items[].name", "ä.ö"})
    void literalPathsSplitAtEveryDotKeepingEmptySegments(String path) {
        assertThat(LiteralFields.segments(path)).containsExactly(path.split("\\.", -1));
    }
}
