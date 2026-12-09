package io.nncdevel.utcp.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.nncdevel.utcp.exception.UtcpSecurityException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HeaderValidatorTest {

    @Test
    void requireValidAcceptsAnOrdinaryHeaderWithSpacesAndTabsInTheValue() {
        assertThatCode(() -> HeaderValidator.requireValid("X-Api-Key", "abc def\tghi")).doesNotThrowAnyException();
    }

    @Test
    void requireValidAcceptsEveryTokenCharacterInTheNameAndAnEmptyValue() {
        assertThatCode(() -> HeaderValidator.requireValid("x!#$%&'*+-.^_`|~9", "")).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"X-Api-Key\r\nX-Injected: yes", "X-Foo\nX-Other: bar", "X-Foo\rX-Other: bar"})
    void requireValidRejectsCrOrLfInTheName(String name) {
        assertThatThrownBy(() -> HeaderValidator.requireValid(name, "v")).isInstanceOf(UtcpSecurityException.class)
                .hasMessageContaining("CR/LF");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "X Foo", "X:Foo", "X(Foo)", "Ä"})
    void requireValidNameRejectsNamesOutsideTheTokenSet(String name) {
        assertThatThrownBy(() -> HeaderValidator.requireValidName(name)).isInstanceOf(UtcpSecurityException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"secret\r\nX-Injected: yes", "a\nb", "a\rb"})
    void requireValidRejectsCrOrLfInTheValueNamingTheHeaderButNotTheValue(String value) {
        assertThatThrownBy(() -> HeaderValidator.requireValid("X-Api-Key", value)).isInstanceOf(
                UtcpSecurityException.class).hasMessageContaining("CR/LF").hasMessageContaining("X-Api-Key")
                .hasMessageNotContaining("secret");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a\0b", "\0"})
    void requireValidValueRejectsNulAndMasksControlCharactersOfTheName(String value) {
        assertThatThrownBy(() -> HeaderValidator.requireValidValue("X\u0001\u007f", value)).isInstanceOf(
                UtcpSecurityException.class).hasMessageContaining("NUL").hasMessageContaining("X??");
    }
}
