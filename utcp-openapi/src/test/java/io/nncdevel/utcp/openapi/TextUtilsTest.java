package io.nncdevel.utcp.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Boundary values for the hand-written scanners. The regular expressions the scanners replace serve as the reference
 * here, in test code only.
 */
class TextUtilsTest {

    private static final Pattern UNICODE_WORD = Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern NON_WORD = Pattern.compile("\\W", Pattern.UNICODE_CHARACTER_CLASS);

    @Test
    void wordCodePointsMatchTheUnicodeWordClassForEveryCodePoint() {
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            boolean expected = UNICODE_WORD.matcher(Character.toString(codePoint)).matches();
            assertThat(TextUtils.isWordCodePoint(codePoint)).as("U+%04X", codePoint).isEqualTo(expected);
        }
    }

    static Stream<Arguments> nonWordReplacements() {
        return Stream.of(
                Arguments.of("", ""),
                Arguments.of("a", "a"),
                Arguments.of("-", "_"),
                Arguments.of("_", "_"),
                Arguments.of("Pet Store", "Pet_Store"),
                Arguments.of(" a ", "_a_"),
                Arguments.of("a--b", "a__b"),
                Arguments.of("caf\u00e9", "caf\u00e9"),
                Arguments.of("e\u0301", "e\u0301"),
                Arguments.of("\u0663\u0664", "\u0663\u0664"),
                Arguments.of("\u5929\u6c17 API", "\u5929\u6c17_API"),
                Arguments.of("a\u200db", "a\u200db"),
                Arguments.of("\u203fx", "\u203fx"),
                Arguments.of("\uD835\uDC00", "\uD835\uDC00"),
                Arguments.of("\uD83D\uDE00", "_"),
                Arguments.of("\uD800", "_"),
                Arguments.of("\u00bd", "_"));
    }

    @ParameterizedTest
    @MethodSource("nonWordReplacements")
    void nonWordCodePointsBecomeOneUnderscoreEach(String text, String expected) {
        assertThat(TextUtils.replaceNonWordCodePoints(text)).isEqualTo(expected)
                .isEqualTo(NON_WORD.matcher(text).replaceAll("_"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|''",
            "a|a",
            "-|_",
            "/pets/{petId}|_pets_petId_",
            "a--b|a_b",
            "a_b|a_b",
            "__|_",
            "a1Z9|a1Z9",
            "caf\u00e9|caf_",
            "\u5929\u6c17|_",
            "a\uD83D\uDE00b|a_b"
    })
    void nonAlphanumericRunsBecomeOneUnderscore(String text, String expected) {
        assertThat(TextUtils.replaceNonAlphanumericRuns(text)).isEqualTo(expected)
                .isEqualTo(text.replaceAll("[^A-Za-z0-9]+", "_"));
    }
}
