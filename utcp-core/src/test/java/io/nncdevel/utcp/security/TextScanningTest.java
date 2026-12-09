package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the hand-written scanners of the security package against {@link String#split} and {@link String#matches},
 * which serve as independent oracles for the expected behavior.
 */
class TextScanningTest {

    @ParameterizedTest
    @ValueSource(strings = {"", "&", "&&", "a", "a&b", "&a", "a&", "a&&b", "a=1&b=2", "ä&ö"})
    void splitKeepingEmptyPartsReturnsEveryPartBetweenSeparators(String text) {
        assertThat(TrustBoundary.splitKeepingEmptyParts(text, '&')).containsExactly(text.split("&", -1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "=", "a", "a=", "=a", "a=b", "a=b=c", "a==b", "ä=ö"})
    void textBeforeReturnsTheTextUpToTheFirstSeparator(String text) {
        assertThat(TrustBoundary.textBefore(text, '=')).isEqualTo(text.split("=", 2)[0]);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "-", "0", "-0", "1", "-1", "123456789012345678", "-123456789012345678",
            "1234567890123456789", "-1234567890123456789", "--1", "1-", "+1", "1.0", " 1", "1 ", "a", "١", "00",
            "99999999999999999x", "/", ":"})
    void shortIntegersAreAnOptionalMinusAndOneToEighteenDigits(String text) {
        assertThat(OAuth2TokenClient.isShortInteger(text)).isEqualTo(text.matches("-?[0-9]{1,18}"));
    }
}
