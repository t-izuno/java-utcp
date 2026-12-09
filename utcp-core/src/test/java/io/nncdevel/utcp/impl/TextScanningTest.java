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
 * Checks the word scanner of {@link TagAndDescriptionWordMatchStrategy} against the Unicode word class of
 * {@link Pattern}, which serves as an independent oracle for the expected behavior.
 */
class TextScanningTest {

    private static final Pattern WORD = Pattern.compile("\\w+", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern WORD_CHARACTER = Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS);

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

    @Test
    void wordCodePointsAreThoseOfTheUnicodeWordClass() {
        List<Integer> mismatches = allCodePoints().filter(c -> TagAndDescriptionWordMatchStrategy
                .isWordCodePoint(c) != WORD_CHARACTER.matcher(Character.toString(c)).matches()).boxed().toList();

        assertThat(mismatches).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a", " ", "a b", " a", "a ", "  a  b  ", "a-b", "a_b", "get weather", "a a", "ä ö",
            "café", "é", "数字123", "١٢٣", "a\u200Db", "𝐀x", "x𝐀", "\uD800", "a\uD800b", "-",
            "--", "a--b", "Ⅻ", "½"})
    void wordsAreTheRunsOfWordCodePoints(String text) {
        assertThat(TagAndDescriptionWordMatchStrategy.words(text)).containsExactlyElementsOf(wordsByPattern(text));
    }
}
