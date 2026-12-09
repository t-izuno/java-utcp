package io.nncdevel.utcp.examples.agent;

import static org.assertj.core.api.Assertions.assertThat;

import io.nncdevel.utcp.examples.agent.ArgumentCheck.IntegerEquals;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.Near;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.PlaceQuery;
import io.nncdevel.utcp.examples.agent.ArgumentCheck.TextEquals;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArgumentCheckTest {

    @ParameterizedTest
    @ValueSource(doubles = {35.0, 35.5, 36.0})
    void nearAcceptsANumberWithinTheTolerance(double lat) {
        assertThat(new Near("lat", 35.5, 0.5).test(Map.of("lat", lat))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(doubles = {34.99, 36.01})
    void nearRejectsANumberOutsideTheTolerance(double lat) {
        assertThat(new Near("lat", 35.5, 0.5).test(Map.of("lat", lat))).isFalse();
    }

    @Test
    void nearRejectsANumberSentAsText() {
        assertThat(new Near("lat", 35.5, 0.5).test(Map.of("lat", "35.5"))).isFalse();
    }

    @Test
    void nearRejectsAMissingArgument() {
        assertThat(new Near("lat", 35.5, 0.5).test(Map.of())).isFalse();
    }

    @Test
    void nearDescribesTheNameAndTheExpectedValue() {
        assertThat(new Near("lat", 35.5, 0.5).describe()).isEqualTo("lat~35.5");
    }

    @Test
    void textEqualsIgnoresCase() {
        assertThat(new TextEquals("units", "metric").test(Map.of("units", "Metric"))).isTrue();
    }

    @Test
    void textEqualsRejectsOtherText() {
        assertThat(new TextEquals("units", "metric").test(Map.of("units", "standard"))).isFalse();
    }

    @Test
    void textEqualsRejectsANonString() {
        assertThat(new TextEquals("units", "metric").test(Map.of("units", 1))).isFalse();
    }

    @Test
    void textEqualsDescribesTheNameAndTheExpectedText() {
        assertThat(new TextEquals("units", "metric").describe()).isEqualTo("units=metric");
    }

    @Test
    void integerEqualsAcceptsAnIntegerAndTheSameNumberWithAFraction() {
        assertThat(new IntegerEquals("cnt", 4).test(Map.of("cnt", 4))).isTrue();
        assertThat(new IntegerEquals("cnt", 4).test(Map.of("cnt", 4.0))).isTrue();
    }

    @Test
    void integerEqualsRejectsAnotherNumber() {
        assertThat(new IntegerEquals("cnt", 4).test(Map.of("cnt", 4.5))).isFalse();
    }

    @Test
    void integerEqualsRejectsANumberSentAsText() {
        assertThat(new IntegerEquals("cnt", 4).test(Map.of("cnt", "4"))).isFalse();
    }

    @Test
    void integerEqualsDescribesTheNameAndTheExpectedValue() {
        assertThat(new IntegerEquals("cnt", 4).describe()).isEqualTo("cnt=4");
    }

    @ParameterizedTest
    @ValueSource(strings = {"London", "london", " London ", "London,GB", "London, England, GB"})
    void placeQueryWithoutCountryAcceptsTheCityWithOrWithoutMoreParts(String query) {
        assertThat(new PlaceQuery(List.of("London"), "").test(Map.of("q", query))).isTrue();
    }

    @Test
    void placeQueryAcceptsAnyOfTheCityNames() {
        assertThat(new PlaceQuery(List.of("New York", "ニューヨーク"), "").test(Map.of("q", "ニューヨーク"))).isTrue();
    }

    @Test
    void placeQueryRejectsAnotherCity() {
        assertThat(new PlaceQuery(List.of("London"), "").test(Map.of("q", "Londonderry,GB"))).isFalse();
    }

    @Test
    void placeQueryRejectsAMissingQuery() {
        assertThat(new PlaceQuery(List.of("London"), "").test(Map.of("lat", 51.5))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"London,GB", "London, gb", "London,England,GB"})
    void placeQueryWithCountryAcceptsTheCountryCodeAsTheLastPart(String query) {
        assertThat(new PlaceQuery(List.of("London"), "GB").test(Map.of("q", query))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"London", "London,UK", "London,CA", "London,GB,CA"})
    void placeQueryWithCountryRejectsAMissingOrOtherCountryCode(String query) {
        assertThat(new PlaceQuery(List.of("London"), "GB").test(Map.of("q", query))).isFalse();
    }

    @Test
    void placeQueryWithCountryRejectsTheRightCountryForAnotherCity() {
        assertThat(new PlaceQuery(List.of("London"), "GB").test(Map.of("q", "Manchester,GB"))).isFalse();
    }

    @Test
    void placeQueryDescribesTheCitiesAndTheCountry() {
        assertThat(new PlaceQuery(List.of("New York", "ニューヨーク"), "").describe()).isEqualTo("q=New York/ニューヨーク");
        assertThat(new PlaceQuery(List.of("London"), "gb").describe()).isEqualTo("q=London,GB");
    }
}
