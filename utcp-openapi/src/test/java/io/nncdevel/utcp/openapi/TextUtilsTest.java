package io.nncdevel.utcp.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Boundary values for the hand-written scanners. The regular expressions the scanners replace serve as the reference
 * here, in test code only.
 */
class TextUtilsTest {

    private static final Pattern UNICODE_WORD = Pattern.compile("\\w", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern NON_WORD = Pattern.compile("\\W", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern HAS_SCHEME = Pattern.compile("^[A-Za-z][A-Za-z0-9+.-]*:.*");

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

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "''|''",
            "_|''",
            "___|''",
            "a|a",
            "_a|a",
            "a_|a",
            "__a_b__|a_b",
            "a__b|a__b"
    })
    void underscoresAreTrimmedAtBothEnds(String text, String expected) {
        assertThat(TextUtils.trimUnderscores(text)).isEqualTo(expected)
                .isEqualTo(text.replaceAll("^_+|_+$", ""));
    }

    @ParameterizedTest
    @CsvSource({
            "200, true",
            "299, true",
            "204, true",
            "2XX, false",
            "300, false",
            "199, false",
            "20, false",
            "2000, false",
            "'', false",
            "2, false",
            "2\u0661\u0662, false",
            "default, false"
    })
    void successStatusCodesAreTwoFollowedByTwoAsciiDigits(String text, boolean expected) {
        assertThat(TextUtils.isSuccessStatusCode(text)).isEqualTo(expected)
                .isEqualTo(text.matches("2[0-9][0-9]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0", "1", "9", "00", "01", "10", "123456789", "1234567890", "999999999", "-1", "1a",
            "a", " 1", "\u0661", "0x1", "+1"})
    void arrayIndexesAreZeroOrUpToNineDigitsWithoutLeadingZero(String token) {
        assertThat(TextUtils.isArrayIndex(token)).isEqualTo(token.matches("0|[1-9][0-9]{0,8}"));
    }

    @Test
    void arrayIndexLimitIsNineDigits() {
        assertThat(TextUtils.isArrayIndex("1".repeat(TextUtils.MAX_INDEX_DIGITS))).isTrue();
        assertThat(TextUtils.isArrayIndex("1".repeat(TextUtils.MAX_INDEX_DIGITS + 1))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "h", "h:", ":", "1http:", "https://x", "HTTPS://x", "a+b.c-d:rest", "a_b:x",
            "relative/path", "/abs/path", "../up", "http", "mailto:x@y", "h:a\nb", "h:a\rb", "h:a\u0085b", "h:a\u2028b",
            "h:a\u2029b", "h\n:x", "x:\t", "\u00e9:x", "a\u00e9:x", "urn:a:b"})
    void schemesAreAnAsciiLetterThenSchemeCharactersThenAColonOnOneLine(String text) {
        assertThat(TextUtils.hasScheme(text)).isEqualTo(HAS_SCHEME.matcher(text).matches());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/", "a", "a/b", "/a", "a/", "//", "a//b", "/a/b/", "~0/~1"})
    void splitAllKeepsEveryEmptyPart(String text) {
        assertThat(TextUtils.splitAll(text, '/')).isEqualTo(List.of(text.split("/", -1)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ";", "a", "a;b", ";a", "a;", "a;b;c", "application/json; charset=utf-8"})
    void beforeFirstReturnsTheTextBeforeTheFirstSeparator(String text) {
        assertThat(TextUtils.beforeFirst(text, ';')).isEqualTo(text.split(";", 2)[0]);
    }

    @ParameterizedTest
    @CsvSource({"10, true", "13, true", "133, true", "8232, true", "8233, true", "9, false", "32, false",
            "12, false", "8234, false"})
    void lineTerminatorsAreTheOnesTheDotDoesNotMatch(int c, boolean expected) {
        assertThat(TextUtils.isLineTerminator((char) c)).isEqualTo(expected)
                .isEqualTo(!Pattern.compile("a.a").matcher("a" + (char) c + "a").matches());
    }
}
