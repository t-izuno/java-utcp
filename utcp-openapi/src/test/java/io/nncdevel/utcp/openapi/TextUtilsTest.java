package io.nncdevel.utcp.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Boundary values for the hand-written scanner. The regular expression it replaces serves as the reference here, in
 * test code only.
 */
class TextUtilsTest {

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
