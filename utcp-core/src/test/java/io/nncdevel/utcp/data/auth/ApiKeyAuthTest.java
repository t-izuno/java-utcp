package io.nncdevel.utcp.data.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ApiKeyAuthTest {

    @ParameterizedTest
    @CsvSource({"header,HEADER", "query,QUERY", "cookie,COOKIE"})
    void locationFromValueReturnsTheLocationWithThatJsonValue(String value, ApiKeyAuth.Location expected) {
        assertThat(ApiKeyAuth.Location.fromValue(value)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HEADER", "body", ""})
    void locationFromValueRejectsAnythingButALowerCaseJsonValue(String value) {
        assertThatThrownBy(() -> ApiKeyAuth.Location.fromValue(value)).isInstanceOf(IllegalArgumentException.class);
    }
}
