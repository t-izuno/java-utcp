package io.nncdevel.utcp.examples.agent;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** A condition on one argument of a tool call, used by the evaluation to judge whether the model passed it right. */
sealed interface ArgumentCheck {

    /**
     * Tells whether the arguments satisfy the condition.
     *
     * @param arguments the arguments of the tool call
     * @return {@code true} when they do
     */
    boolean test(Map<String, Object> arguments);

    /**
     * Describes the condition for the evaluation table.
     *
     * @return the description, such as {@code lat~35.69}
     */
    String describe();

    /**
     * A number within a tolerance of the expected value.
     *
     * @param name the argument name
     * @param expected the expected value
     * @param tolerance the largest accepted difference
     */
    record Near(String name, double expected, double tolerance) implements ArgumentCheck {

        @Override
        public boolean test(Map<String, Object> arguments) {
            return arguments.get(name) instanceof Number number
                    && Math.abs(number.doubleValue() - expected) <= tolerance;
        }

        @Override
        public String describe() {
            return name + "~" + expected;
        }
    }

    /**
     * A string equal to the expected text, ignoring case.
     *
     * @param name the argument name
     * @param expected the expected text
     */
    record TextEquals(String name, String expected) implements ArgumentCheck {

        @Override
        public boolean test(Map<String, Object> arguments) {
            return arguments.get(name) instanceof String text && text.equalsIgnoreCase(expected);
        }

        @Override
        public String describe() {
            return name + "=" + expected;
        }
    }

    /**
     * A whole number equal to the expected value.
     *
     * @param name the argument name
     * @param expected the expected value
     */
    record IntegerEquals(String name, long expected) implements ArgumentCheck {

        @Override
        public boolean test(Map<String, Object> arguments) {
            return arguments.get(name) instanceof Number number && number.doubleValue() == expected;
        }

        @Override
        public String describe() {
            return name + "=" + expected;
        }
    }

    /**
     * A direct geocoding query {@code q} of the form {@code City,CountryCode}: the part before the first comma is one
     * of the accepted city names, and, when a country code is expected, the part after the last comma is that code.
     *
     * @param cityNames the accepted city names, compared ignoring case and surrounding spaces
     * @param countryCode the expected ISO 3166 country code, or an empty string when any or none is accepted
     */
    record PlaceQuery(List<String> cityNames, String countryCode) implements ArgumentCheck {

        /** The argument that holds the query. */
        static final String QUERY = "q";

        /**
         * Copies the city names.
         *
         * @param cityNames copied
         * @param countryCode stored as given
         */
        public PlaceQuery {
            cityNames = List.copyOf(cityNames);
            Objects.requireNonNull(countryCode, "countryCode");
        }

        @Override
        public boolean test(Map<String, Object> arguments) {
            if (!(arguments.get(QUERY) instanceof String query)) {
                return false;
            }
            int firstComma = query.indexOf(',');
            String city = query;
            if (firstComma >= 0) {
                city = query.substring(0, firstComma);
            }
            String trimmedCity = city.strip();
            boolean cityMatches = cityNames.stream().anyMatch(name -> name.equalsIgnoreCase(trimmedCity));
            if (!cityMatches || countryCode.isEmpty()) {
                return cityMatches;
            }
            return firstComma >= 0 && query.substring(query.lastIndexOf(',') + 1).strip().equalsIgnoreCase(
                    countryCode);
        }

        @Override
        public String describe() {
            String cities = String.join("/", cityNames);
            if (countryCode.isEmpty()) {
                return QUERY + "=" + cities;
            }
            return QUERY + "=" + cities + "," + countryCode.toUpperCase(Locale.ROOT);
        }
    }
}
